package com.qingling.vent;

import com.qingling.vent.calc.DemandCalculator;
import com.qingling.vent.io.MineJsonLoader;
import com.qingling.vent.json.Json;
import com.qingling.vent.model.DemandConfig;
import com.qingling.vent.model.Edge;
import com.qingling.vent.model.Fan;
import com.qingling.vent.model.FanCurve;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.Node;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WorkingFace;
import com.qingling.vent.regulation.WindowFormula;
import com.qingling.vent.regulation.WindowOptimizer;
import com.qingling.vent.service.ReverseReport;
import com.qingling.vent.service.VentilationService;
import com.qingling.vent.web.VentilationHttpServer;
import com.sun.net.httpserver.HttpServer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 零依赖自检：`./build.sh test` 运行。全部通过则退出码 0。
 */
public class SelfTest {

    static int passed = 0;
    static int failed = 0;

    public static void main(String[] args) throws Exception {
        testDemandFormulas();
        testWindowFormula();
        testJsonRoundtrip();
        testAnalyticSingleLoop();

        MineNetwork mine = loadMine();
        VentilationService svc = new VentilationService(mine);
        testLargeNetworkBaseline(svc);
        testSystemCurveCrossCheck(svc);
        OptimizationResult opt = testOptimizer(svc);
        testReverse(svc, opt.best);
        testHttpSmoke(svc);

        System.out.println("\n========================================");
        System.out.println("SELFTEST RESULT: " + passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------

    static void check(boolean cond, String msg) {
        if (cond) {
            passed++;
            System.out.println("  PASS  " + msg);
        } else {
            failed++;
            System.out.println("  FAIL  " + msg);
        }
    }

    static void approx(double a, double b, double tol, String msg) {
        check(Math.abs(a - b) <= tol, msg + String.format(" (got %.6f, expected %.6f ± %.1e)", a, b, tol));
    }

    static MineNetwork loadMine() throws Exception {
        Path p = Path.of("data", "qingling-mine.json");
        if (Files.exists(p)) {
            return MineJsonLoader.load(p);
        }
        return MineJsonLoader.loadClasspath("/data/qingling-mine.json");
    }

    // ------------------------------------------------------------------ 需求公式

    static void testDemandFormulas() {
        System.out.println("\n[test] 三因素需风量公式");
        DemandConfig cfg = DemandConfig.defaults();
        // 10 人 -> 40 m3/min = 0.6667 m3/s；30kg/25min -> 0.5；60kW -> 3.6（柴油控制）
        WorkingFace f = new WorkingFace("T1", "测试面", "E1", "stope", 10, 30, 25, 60);
        FaceDemand d = DemandCalculator.compute(f, cfg);
        approx(d.qPerson, 40.0 / 60, 1e-9, "人数风量 = 4*m3/min*N/60");
        approx(d.qBlast, 25.0 * 30 / 25 / 60, 1e-9, "炸药风量 = 25*A/t/60");
        approx(d.qDiesel, 3.6 * 60 / 60, 1e-9, "柴油风量 = 3.6*P/60");
        approx(d.required, 3.6, 1e-9, "取三者最大值（柴油）");
        check("diesel".equals(d.dominant), "控制因素识别为 diesel");

        WorkingFace f2 = new WorkingFace("T2", "纯人工作业", "E2", "development", 20, 10, 25, 0);
        FaceDemand d2 = DemandCalculator.compute(f2, cfg);
        approx(d2.required, 80.0 / 60, 1e-9, "无柴油时人数控制");
        check("person".equals(d2.dominant), "控制因素识别为 person");

        WorkingFace f3 = new WorkingFace("T3", "大爆破", "E3", "stope", 6, 60, 20, 0);
        FaceDemand d3 = DemandCalculator.compute(f3, cfg);
        approx(d3.qBlast, 25.0 * 60 / 20 / 60, 1e-9, "大爆破炸药风量");
        check("blast".equals(d3.dominant), "控制因素识别为 blast");
    }

    // ------------------------------------------------------------------ 风窗公式

    static void testWindowFormula() {
        System.out.println("\n[test] 风窗面积-风阻换算");
        WindowFormula wf = new WindowFormula(DemandConfig.defaults());
        approx(wf.resistanceOfArea(1.0), 1.0, 1e-12, "R=K/S² (S=1,K=1) => R=1");
        approx(wf.areaOfResistance(4.0), 0.5, 1e-12, "R=4 => S=0.5");
        double[] pw = wf.mapToPhysicalWindow(100.0, 10.0); // 理论 S=0.1 < min 0.25 -> 限幅
        check(pw[0] >= 0.25 - 1e-9 && pw[1] <= wf.maxResistance() + 1e-9, "极小开口被最小面积限幅");
        double[] pw2 = wf.mapToPhysicalWindow(0.001, 10.0); // 理论 S=31.6 > max 6 -> 限幅
        check(pw2[0] <= 6.0 + 1e-9, "超大开口被最大面积限幅");
    }

    // ------------------------------------------------------------------ JSON

    static void testJsonRoundtrip() {
        System.out.println("\n[test] JSON 解析/序列化");
        String s = "{\"a\":1,\"b\":[1,2.5,\"中文\"],\"c\":{\"d\":true}}";
        Map<?, ?> m = Json.object(s);
        check(((Number) m.get("a")).longValue() == 1, "整数解析");
        check(Math.abs(((Number) ((java.util.List<?>) m.get("b")).get(1)).doubleValue() - 2.5) < 1e-12, "小数解析");
        check("中文".equals(((java.util.List<?>) m.get("b")).get(2)), "UTF-8 字符串");
        String out = Json.stringify(m);
        check(out.contains("中文"), "序列化保留中文");
        check(Json.object(out).containsKey("c"), "往返一致");
    }

    // ------------------------------------------------------------------ 解析小网络

    static MineNetwork buildAnalyticNetwork() {
        MineNetwork net = new MineNetwork("解析测试矿", "TEST", "single loop", DemandConfig.defaults());
        net.addNode(new Node("N0", "大气", "atmosphere", 0, 0, 0));
        net.addNode(new Node("N1", "回风侧", "junction", 0, 100, 0));
        net.addNode(new Node("N2", "进风侧", "junction", 0, 0, 100));
        // 风机分支 N1 -> N0，曲线 H=3000-10Q（线性）
        net.addEdge(new Edge("E_F", "主扇", "N1", "N0", "fan", 0.0, 5, 20, false, null, 100, 0, 0, 0));
        net.addFan(new Fan("F_MAIN", "测试主扇", "E_F",
                FanCurve.constantEfficiency(3000, -10, 0, 0.8, 0, 200), null, 100));
        // 两条被动分支构成单回路，R 各 0.5
        net.addEdge(new Edge("E_A", "被动A", "N0", "N2", "roadway", 0.5, 100, 10, true, null, 0, 0, 0, 100));
        net.addEdge(new Edge("E_B", "被动B", "N2", "N1", "roadway", 0.5, 100, 10, true, null, 0, 100, 100, 0));
        return net;
    }

    static void testAnalyticSingleLoop() {
        System.out.println("\n[test] 解析单回路（H=3000-10Q，ΣR=1）");
        MineNetwork net = buildAnalyticNetwork();
        var solver = new com.qingling.vent.solver.NetworkSolver(net);
        SolveResult r = solver.solve(solver.newOptions());
        check(r.converged, "牛顿迭代收敛");
        check(r.maxLoopResidual < 1e-6, "回路残差 < 1e-6 Pa (实际 " + r.maxLoopResidual + ")");
        check(r.maxNodeBalance < 1e-8, "节点平衡 < 1e-8");
        // 解析解 Q=50, H=2500
        approx(Math.abs(r.flows[0]), 50.0, 1e-4, "风机分支流量 = 50 m³/s");
        approx(Math.abs(r.flows[1]), 50.0, 1e-4, "分支A流量 = 50");
        approx(Math.abs(r.flows[2]), 50.0, 1e-4, "分支B流量 = 50");
        SolveResult.FanPoint fp = r.fanPoints.get(0);
        approx(fp.headPa, 2500.0, 1e-3, "风机工作点 H = 2500 Pa");

        // 反风：反转曲线缺省 0.85 缩放，流量应反向
        var opt = solver.newOptions();
        opt.reverseMode = true;
        SolveResult rr = solver.solve(opt);
        check(rr.converged, "反风工况收敛");
        check(rr.flows[0] < -10, "风机分支流量反号（q=" + rr.flows[0] + "）");
        check(rr.maxLoopResidual < 1e-5, "反风回路闭合");
    }

    // ------------------------------------------------------------------ 大数据集

    static void testLargeNetworkBaseline(VentilationService svc) {
        System.out.println("\n[test] 虚构中型矿基线解算（278 分支）");
        MineNetwork net = svc.network();
        check(net.edges.size() >= 200, "分支数 >= 200（实际 " + net.edges.size() + "）");
        check(net.nodes.size() >= 150, "节点数 >= 150（实际 " + net.nodes.size() + "）");
        check(net.faces.size() >= 30, "工作面 >= 30（实际 " + net.faces.size() + "）");
        SolveResult r = svc.baseline();
        check(r.converged, "基线解算收敛（method=" + r.method + "，iter=" + r.iterations + "）");
        check(r.maxNodeBalance < 1e-8, "最大节点平衡残差 < 1e-8（" + r.maxNodeBalance + "）");
        check(r.maxLoopResidual < 1e-3, "最大回路残差 < 1e-3 Pa（" + r.maxLoopResidual + "）");
        check(r.loopCount >= 40, "独立回路数 >= 40（" + r.loopCount + "）");
        SolveResult.FanPoint fp = svc.mainPoint(r, net.mainFan().id);
        check(fp.q > 100 && fp.q < 220, "主扇流量在合理区间 100~220 m³/s（" + fp.q + "）");
        check(fp.headPa > 1500 && fp.headPa < 4500, "主扇风压在合理区间 1500~4500 Pa（" + fp.headPa + "）");
        check(fp.shaftPowerKw > 300 && fp.shaftPowerKw < 1000, "主扇轴功率 300~1000 kW（" + fp.shaftPowerKw + "）");
        // 局扇回路：10 个掘进面全部达标（局扇曲线按需求标定）
        int devMet = 0;
        for (WorkingFace wf : net.faces) {
            if ("development".equals(wf.kind)) {
                FaceDemand d = svc.demandOf(wf.id);
                if (r.faceFlow(wf, net) >= d.target - 1e-4) {
                    devMet++;
                }
            }
        }
        check(devMet == 10, "10 个掘进工作面（局扇回路）基线全部达标（" + devMet + "/10）");
    }

    static void testSystemCurveCrossCheck(VentilationService svc) {
        System.out.println("\n[test] 系统阻力曲线扫描与交点互证");
        SolveResult base = svc.baseline();
        var curve = svc.systemCurve(base, Map.of());
        check(curve.points().length >= 5, "扫描曲线点数 >= 5（" + curve.points().length + "）");
        double[] inter = curve.intersection();
        SolveResult.FanPoint fp = svc.mainPoint(base, svc.network().mainFan().id);
        check(inter != null, "求得风机-网络交点");
        if (inter != null) {
            approx(inter[0], fp.q, Math.max(2.0, fp.q * 0.02), "扫描交点 Q 与回路解算一致");
            approx(inter[1], fp.headPa, Math.max(50.0, fp.headPa * 0.03), "扫描交点 H 与回路解算一致");
        }
    }

    // ------------------------------------------------------------------ 优化

    static OptimizationResult testOptimizer(VentilationService svc) {
        System.out.println("\n[test] 风窗优化（4 策略，约 1~3 秒）");
        WindowOptimizer.Config cfg = new WindowOptimizer.Config();
        cfg.schemeCount = 4;
        OptimizationResult opt = new WindowOptimizer(svc.network(), svc.solver()).optimize(cfg);
        check(opt.best != null && opt.best.feasible, "至少一套方案全部工作面达标");
        long feasible = opt.schemes.stream().filter(s -> s.feasible).count();
        check(feasible >= 2, "存在 >=2 套互不相同的可行方案（实际 " + feasible + "）");
        check(opt.schemes.size() >= 2, "返回多套方案（" + opt.schemes.size() + "），体现方案不唯一");

        RegulationScheme best = opt.best;
        if (best != null) {
            check(!best.windows.isEmpty(), "推荐方案包含风窗设置（" + best.windows.size() + " 道）");
            double minA = svc.network().config.windowMinArea;
            double maxA = svc.network().config.windowMaxArea;
            boolean areasOk = best.windows.stream()
                    .allMatch(w -> w.openingAreaM2 >= minA - 1e-9 && w.openingAreaM2 <= maxA + 1e-9);
            check(areasOk, "所有风窗开口面积在物理限幅内 [" + minA + "," + maxA + "]");
            // 权威核验：best.solved 即施加实际风阻后的完整解
            int met = 0;
            for (WorkingFace wf : svc.network().faces) {
                FaceDemand d = svc.demandOf(wf.id);
                if (best.solved.faceFlow(wf, svc.network()) >= d.target - 1e-4) {
                    met++;
                }
            }
            check(met == svc.network().faces.size(), "推荐方案权威核验：40/40 工作面达标（" + met + "）");
            check(best.solved.maxLoopResidual < 1e-3, "推荐方案解算回路闭合残差 < 1e-3 Pa");
            double baseP = opt.baseline.mainFanShaftPowerKw(svc.network());
            check(best.mainFanPowerKw <= baseP + 1.0,
                    "推荐方案主扇功率不高于基线（" + fmt(best.mainFanPowerKw) + " vs " + fmt(baseP) + " kW）");
            // 方案间风窗集合确实不同（非唯一）
            long distinct = opt.schemes.stream().filter(s -> s.feasible)
                    .map(s -> s.windows.stream().map(w -> w.edgeId + "@" + Math.round(w.openingAreaM2 * 100)).sorted().toList())
                    .distinct().count();
            check(distinct >= 2, "可行方案的风窗布置签名互不相同（" + distinct + " 种）");
        }
        return opt;
    }

    // ------------------------------------------------------------------ 反风

    static void testReverse(VentilationService svc, RegulationScheme best) {
        System.out.println("\n[test] 反风演习");
        ReverseReport rr = svc.reverseDrill(best);
        check(rr.converged, "正向/无窗反风/带窗反风三工况均收敛");
        check(rr.reversalFraction >= 0.95,
                "风流方向翻转比例 >= 95%（" + String.format("%.1f%%", 100 * rr.reversalFraction)
                        + "，" + rr.flippedBranches + "/" + rr.countedBranches + "）");
        check(rr.medianMagnitudeRatio > 0.6, "反风风量幅值比中位数 > 0.6（" + fmt(rr.medianMagnitudeRatio) + "）");
        check(rr.mainReverseQ > 50, "反风主扇流量为有效工况（" + fmt(rr.mainReverseQ, 1) + " m³/s）");
        check(rr.reverseClean.maxLoopResidual < 1e-3, "反风回路闭合残差 < 1e-3 Pa");
    }

    // ------------------------------------------------------------------ HTTP

    static void testHttpSmoke(VentilationService svc) throws Exception {
        System.out.println("\n[test] HTTP REST 服务冒烟");
        HttpServer server = new VentilationHttpServer(svc).start(0);
        int port = server.getAddress().getPort();
        HttpClient client = HttpClient.newHttpClient();
        try {
            HttpResponse<String> h = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            check(h.statusCode() == 200 && h.body().contains("\"ok\":true"), "GET /api/health 200");

            HttpResponse<String> m = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/mine")).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            check(m.statusCode() == 200 && m.body().contains("qingling") == false && m.body().contains("青岭铁矿"),
                    "GET /api/mine 返回矿井 JSON（" + m.body().length() + " bytes）");

            String solveBody = "{\"curve\":false,\"flows\":false}";
            HttpResponse<String> s = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/solve"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(solveBody, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            check(s.statusCode() == 200 && s.body().contains("\"converged\":true"), "POST /api/solve 收敛");

            String winBody = "{\"windows\":[{\"edgeId\":\"E_CONN_W_L0\",\"openingAreaM2\":1.5}]}";
            HttpResponse<String> w = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/solve"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(winBody, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            check(w.statusCode() == 200 && w.body().contains("fanPoints"), "POST /api/solve 支持风窗面积输入");

            HttpResponse<String> page = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            check(page.statusCode() == 200 && page.body().contains("通风网络解算"), "GET / 仪表盘 HTML");
        } finally {
            server.stop(0);
        }
    }

    static String fmt(double v) {
        return fmt(v, 2);
    }

    static String fmt(double v, int digits) {
        return String.format(java.util.Locale.ROOT, "%." + digits + "f", v);
    }
}
