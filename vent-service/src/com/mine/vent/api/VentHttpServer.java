package com.mine.vent.api;

import com.mine.vent.data.SampleMine;
import com.mine.vent.io.MineDataLoader;
import com.mine.vent.model.Branch;
import com.mine.vent.model.FaceRequirement;
import com.mine.vent.model.MineData;
import com.mine.vent.model.SolveResult;
import com.mine.vent.solve.AirDemandCalculator;
import com.mine.vent.solve.ReversalService;
import com.mine.vent.solve.VentService;
import com.mine.vent.util.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 通风网络解算 HTTP 服务（JDK 内置 HttpServer，无第三方依赖）。
 *
 * 路由：
 *  GET  /health                       健康检查
 *  GET  /api/mine/sample              内置示例矿完整数据
 *  POST /api/mine/load                装载 JSON 网络数据并做拓扑校验
 *  POST /api/solve                    完整解算：需风计算+网络解算+风窗设计
 *  POST /api/solve/natural            仅自然分网（不加风窗）
 *  POST /api/demand                   只算各工作面需风量
 *  POST /api/reversal                 反风演习解算与反风率校核
 */
public class VentHttpServer {

    private final int port;
    private HttpServer server;
    private final VentService service = new VentService();

    public VentHttpServer(int port) {
        this.port = port;
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/health", this::health);
        server.createContext("/api/mine/sample", this::sample);
        server.createContext("/api/mine/load", this::load);
        server.createContext("/api/solve/natural", this::solveNatural);
        server.createContext("/api/solve", this::solve);
        server.createContext("/api/demand", this::demand);
        server.createContext("/api/reversal", this::reversal);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
    }

    public void stop() {
        if (server != null) server.stop(0);
    }

    private void health(HttpExchange ex) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "UP");
        body.put("service", "mine-ventilation-network-solver");
        writeJson(ex, 200, body);
    }

    private void sample(HttpExchange ex) throws IOException {
        writeJson(ex, 200, MineDataLoader.toMap(SampleMine.create()));
    }

    private void load(HttpExchange ex) throws IOException {
        try {
            MineData mine = MineDataLoader.fromJson(readBody(ex));
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("ok", true);
            resp.put("mineName", mine.mineName);
            resp.put("nodes", mine.nodeCount);
            resp.put("branches", mine.branches.size());
            resp.put("fans", mine.fans.size());
            resp.put("faces", mine.faces.size());
            writeJson(ex, 200, resp);
        } catch (Exception e) {
            error(ex, 400, e.getMessage());
        }
    }

    private void solve(HttpExchange ex) throws IOException {
        runSolve(ex, true);
    }

    private void solveNatural(HttpExchange ex) throws IOException {
        runSolve(ex, false);
    }

    private void runSolve(HttpExchange ex, boolean withRegulators) throws IOException {
        try {
            MineData mine = MineDataLoader.fromJson(readBody(ex));
            SolveResult result = service.solve(mine, withRegulators);
            writeJson(ex, result.converged ? 200 : 422, result.toMap());
        } catch (Exception e) {
            error(ex, 400, e.getMessage());
        }
    }

    private void demand(HttpExchange ex) throws IOException {
        try {
            MineData mine = MineDataLoader.fromJson(readBody(ex));
            Map<String, AirDemandCalculator.Entry> entries = new AirDemandCalculator(mine).apply();
            Map<String, Object> resp = new LinkedHashMap<>();
            for (Map.Entry<String, AirDemandCalculator.Entry> e : entries.entrySet()) {
                FaceRequirement.Demand d = e.getValue().demand;
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("name", mine.faces.get(e.getKey()).name);
                dm.put("byWorkers_m3s", round(d.byWorkers));
                dm.put("byExplosive_m3s", round(d.byExplosive));
                dm.put("byDiesel_m3s", round(d.byDiesel));
                dm.put("byMinVelocity_m3s", round(d.byMinVelocity));
                dm.put("required_m3s", d.required);
                dm.put("required_m3min", round(d.required * 60));
                dm.put("governing", d.governing);
                resp.put(e.getKey(), dm);
            }
            writeJson(ex, 200, resp);
        } catch (Exception e) {
            error(ex, 400, e.getMessage());
        }
    }

    private void reversal(HttpExchange ex) throws IOException {
        try {
            Map<String, Object> req = Json.parseObject(readBody(ex));
            double ratio = Json.dbl(req, "reverseRatio", 0.6);
            MineData normal = MineDataLoader.fromJson(Json.write(req.get("mine")));

            SolveResult normalResult = service.solve(normal, true);
            if (!normalResult.converged) {
                error(ex, 422, "正常工况解算失败，无法进行反风校核");
                return;
            }
            double[] normalQ = new double[normal.branches.size()];
            for (int j = 0; j < normalQ.length; j++) normalQ[j] = normal.branches.get(j).q;

            ReversalService rev = new ReversalService(normal, ratio);
            MineData reversed = rev.buildReversedData(normal);
            // 反风保持正常风窗配置，只做自然分网与反风率校核
            SolveResult reverseResult = service.solve(reversed, false);
            reverseResult.reversed = true;

            Map<String, Object> resp = new LinkedHashMap<>(reverseResult.toMap());
            resp.put("targetReverseRatio", ratio);
            java.util.List<Map<String, Object>> checks = new java.util.ArrayList<>();
            for (ReversalService.FaceReverseCheck c : rev.checkFaces(normalQ, extractQ(reversed))) {
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("faceId", c.faceId);
                cm.put("normalQ", round(c.normalQ));
                cm.put("reverseQ", round(c.reverseQ));
                cm.put("ratio", round(c.ratio));
                cm.put("pass", c.pass);
                checks.add(cm);
            }
            resp.put("reverseChecks", checks);
            writeJson(ex, reverseResult.converged ? 200 : 422, resp);
        } catch (Exception e) {
            error(ex, 400, e.getMessage());
        }
    }

    private static double[] extractQ(MineData m) {
        double[] q = new double[m.branches.size()];
        for (int j = 0; j < q.length; j++) q[j] = m.branches.get(j).q;
        return q;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeJson(HttpExchange ex, int code, Object body) throws IOException {
        byte[] payload = Json.writePretty(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, payload.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(payload);
        }
    }

    private static void error(HttpExchange ex, int code, String message) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", message == null ? "未知错误" : message);
        writeJson(ex, code, body);
    }

    private static double round(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
