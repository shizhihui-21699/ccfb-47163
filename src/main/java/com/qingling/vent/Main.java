package com.qingling.vent;

import com.qingling.vent.cli.DemoReport;
import com.qingling.vent.json.Json;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WindowPlacement;
import com.qingling.vent.model.WorkingFace;
import com.qingling.vent.service.ReverseReport;
import com.qingling.vent.service.VentilationService;
import com.qingling.vent.web.ApiViews;
import com.qingling.vent.web.VentilationHttpServer;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 命令行入口：
 * <pre>
 *   java -cp ... com.qingling.vent.Main demo [mine.json]   端到端解算+调风优化+反风，写 output/ 报告
 *   java -cp ... com.qingling.vent.Main serve [port] [mine.json]  启动 REST 服务与仪表盘
 * </pre>
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        String cmd = args.length > 0 ? args[0] : "demo";
        switch (cmd) {
            case "demo" -> runDemo(args.length > 1 ? Path.of(args[1]) : Path.of("data", "qingling-mine.json"));
            case "serve" -> runServe(
                    args.length > 1 ? Integer.parseInt(args[1]) : 8080,
                    args.length > 2 ? Path.of(args[2]) : Path.of("data", "qingling-mine.json"));
            default -> {
                System.err.println("Unknown command: " + cmd + " (use demo | serve)");
                System.exit(2);
            }
        }
    }

    private static VentilationService loadService(Path path) throws IOException {
        if (Files.exists(path)) {
            return VentilationService.loadFile(path);
        }
        // 回退到 classpath（build.sh 会把 data/*.json 拷入 classes）
        return VentilationService.loadClasspath("/data/qingling-mine.json");
    }

    // ------------------------------------------------------------------ demo

    private static void runDemo(Path dataPath) throws Exception {
        VentilationService svc = loadService(dataPath);
        MineNetwork net = svc.network();
        Path outDir = Path.of("output");
        Files.createDirectories(outDir);

        System.out.println("==============================================================");
        System.out.println("  " + net.name + "  通风网络解算与调风优化");
        System.out.println("  " + net.code);
        System.out.println("==============================================================");
        System.out.printf(Locale.ROOT, "网络规模：节点 %d，分支 %d（可调风巷道 %d），风机 %d，需风工作面 %d%n",
                net.nodes.size(), net.edges.size(),
                net.edges.stream().filter(e -> e.regulable).count(),
                net.fans.size(), net.faces.size());

        // 1) 基线解算 + 特性曲线交点
        SolveResult baseline = svc.baseline();
        SolveResult.FanPoint mainFp = svc.mainPoint(baseline, net.mainFan().id);
        var curve = svc.systemCurve(baseline, java.util.Map.of());
        double[] inter = curve.intersection();
        System.out.printf(Locale.ROOT, "%n[1] 基线网络解算：converged=%s method=%s iter=%d 用时=%dms%n",
                baseline.converged, baseline.method, baseline.iterations, baseline.elapsedMs);
        System.out.printf(Locale.ROOT, "    节点平衡最大残差=%.2e m3/s，回路闭合最大残差=%.2e Pa（独立回路 %d）%n",
                baseline.maxNodeBalance, baseline.maxLoopResidual, baseline.loopCount);
        System.out.printf(Locale.ROOT, "    主扇工作点：Q=%.1f m3/s（%.0f m3/min），H=%.0f Pa，η=%.2f，轴功率=%.1f kW%n",
                mainFp.q, mainFp.q * 60, mainFp.headPa, mainFp.efficiency, mainFp.shaftPowerKw);
        if (inter != null) {
            System.out.printf(Locale.ROOT, "    系统阻力曲线扫描交点：Q=%.1f m3/s，H=%.0f Pa（与回路解算互证）%n",
                    inter[0], inter[1]);
        }
        int baseMet = 0;
        List<String> baseDeficit = new ArrayList<>();
        for (WorkingFace wf : net.faces) {
            FaceDemand d = svc.demandOf(wf.id);
            double q = baseline.faceFlow(wf, net);
            if (q >= d.target - 1e-4) {
                baseMet++;
            } else {
                baseDeficit.add(String.format(Locale.ROOT, "%s(%s) Q=%.2f<T=%.2f",
                        wf.id, wf.name, q, d.target));
            }
        }
        System.out.printf(Locale.ROOT, "    基线达标工作面：%d/%d；不达标 %d 个%n",
                baseMet, net.faces.size(), baseDeficit.size());
        baseDeficit.forEach(s -> System.out.println("      缺口: " + s));

        // 2) 调风优化
        System.out.println("\n[2] 调节风窗优化（灵敏度探针 + 二分定径 + 精简 + 多策略）...");
        OptimizationResult opt = svc.optimize(4);
        System.out.println("    " + opt.note + "（耗时 " + opt.elapsedMs + " ms）");
        for (RegulationScheme s : opt.schemes) {
            System.out.printf(Locale.ROOT, "    - 策略 %-9s feasible=%-5s 风窗=%2d  主扇功率=%6.1f kW (%+.1f kW)  总附加R=%.2f%n",
                    s.policy, s.feasible, s.windowCount(), s.mainFanPowerKw, s.powerDeltaKw, s.totalAddedResistance);
        }
        RegulationScheme best = opt.best;
        if (best == null) {
            System.out.println("    !! 未得到全达标方案，仍写出诊断结果");
        } else {
            System.out.println("    推荐方案：" + best.policy + " —— " + best.description);
            for (WindowPlacement w : best.windows) {
                System.out.printf(Locale.ROOT, "      风窗 %-14s 开口 %5.2f m2  附加R=%7.3f  %s%n",
                        w.edgeId, w.openingAreaM2, w.addedResistance, w.edgeName);
            }
        }

        // 3) 反风演习
        System.out.println("\n[3] 反风演习解算（主扇反转特性，全网络有符号流量）...");
        ReverseReport rev = svc.reverseDrill(best);
        System.out.printf(Locale.ROOT, "    反风收敛=%s；风流方向翻转分支 %d/%d（%.1f%%），|Q反|/|Q正| 中位数=%.2f%n",
                rev.converged, rev.flippedBranches, rev.countedBranches,
                100 * rev.reversalFraction, rev.medianMagnitudeRatio);
        System.out.printf(Locale.ROOT, "    主扇：正向 Q=%.1f H=%.0f P=%.1f kW → 反风 Q=%.1f H=%.0f P=%.1f kW%n",
                rev.mainForwardQ, rev.mainForwardH, rev.mainForwardPowerKw,
                rev.mainReverseQ, rev.mainReverseH, rev.mainReversePowerKw);

        // 4) 写出产物
        Files.writeString(outDir.resolve("optimization.json"),
                Json.stringify(ApiViews.optimizationJson(svc, opt)), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("baseline-solve.json"),
                Json.stringify(ApiViews.solveJson(svc, baseline, true, curve)), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("reverse.json"),
                Json.stringify(ApiViews.reverseJson(rev)), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("通风解算报告.md"),
                DemoReport.markdown(svc, baseline, curve, opt, rev), StandardCharsets.UTF_8);
        System.out.println("\n[4] 已写出：output/通风解算报告.md、output/optimization.json、"
                + "output/baseline-solve.json、output/reverse.json");
        System.out.println("    启动可视化服务：./run.sh serve  (或 java ... Main serve 8080)");
    }

    // ------------------------------------------------------------------ serve

    private static void runServe(int port, Path dataPath) throws Exception {
        VentilationService svc = loadService(dataPath);
        VentilationHttpServer server = new VentilationHttpServer(svc);
        HttpServer http = server.start(port);
        System.out.println("青岭铁矿通风解算服务已启动：");
        System.out.println("  仪表盘:  http://localhost:" + port + "/");
        System.out.println("  健康:    http://localhost:" + port + "/api/health");
        System.out.println("  矿井数据: http://localhost:" + port + "/api/mine");
        System.out.println("  解算:    POST http://localhost:" + port + "/api/solve");
        System.out.println("  调风优化: POST http://localhost:" + port + "/api/optimize");
        System.out.println("  反风演习: POST http://localhost:" + port + "/api/reverse");
        System.out.println("Mine: " + svc.network().name + " (" + svc.network().edges.size()
                + " edges, " + svc.network().faces.size() + " faces)");
        Thread.currentThread().join();
        http.stop(0);
    }
}
