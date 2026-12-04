package com.qingling.vent.web;

import com.qingling.vent.json.Json;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.service.ReverseReport;
import com.qingling.vent.service.VentilationService;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * 零依赖 REST 服务（JDK 内置 HttpServer）。
 *
 * <pre>
 *   GET  /api/health      健康检查
 *   GET  /api/mine        矿井网络输入 + 三类需风参数
 *   POST /api/solve       解算 {reverse, windows:[{edgeId,openingAreaM2}], addedResistance:{...}, curve, flows}
 *   POST /api/optimize    调风优化 {schemes}
 *   POST /api/reverse     反风演习 {withPlan}
 *   GET  /                可视化仪表盘（classpath:/web/index.html）
 * </pre>
 */
public final class VentilationHttpServer {

    private final VentilationService svc;
    private volatile OptimizationResult cachedOptimization;

    public VentilationHttpServer(VentilationService svc) {
        this.svc = svc;
    }

    public HttpServer start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        return server;
    }

    private void handle(HttpExchange ex) {
        try {
            addCors(ex);
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            if ("OPTIONS".equals(method)) {
                ex.sendResponseHeaders(204, -1);
                ex.close();
                return;
            }
            if ("GET".equals(method) && ("/".equals(path) || "/index.html".equals(path))) {
                serveDashboard(ex);
                return;
            }
            if (path.startsWith("/api/")) {
                handleApi(ex, method, path);
                return;
            }
            sendJson(ex, 404, Map.of("error", "not found: " + path));
        } catch (Exception e) {
            try {
                sendJson(ex, 500, Map.of("error", String.valueOf(e.getMessage()),
                        "type", e.getClass().getSimpleName()));
            } catch (IOException ignored) {
            }
        } finally {
            ex.close();
        }
    }

    private void handleApi(HttpExchange ex, String method, String path) throws IOException {
        switch (path) {
            case "/api/health" -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ok", true);
                m.put("service", "qingling-ventilation");
                m.put("mine", svc.network().name);
                m.put("edges", svc.network().edges.size());
                m.put("faces", svc.network().faces.size());
                sendJson(ex, 200, m);
            }
            case "/api/mine" -> sendJson(ex, 200, ApiViews.mineJson(svc));
            case "/api/solve" -> {
                Map<String, Object> body = readBody(ex);
                boolean reverse = Json.bool(body, "reverse", false);
                Map<String, Double> added = parseWindows(body);
                Map<String, Object> ar = Json.obj(body, "addedResistance");
                if (ar != null) {
                    for (Map.Entry<String, Object> e : ar.entrySet()) {
                        added.put(e.getKey(), ((Number) e.getValue()).doubleValue());
                    }
                }
                SolveResult res = svc.solve(reverse, added);
                VentilationService.SystemCurveData curve = null;
                if (!reverse && Json.bool(body, "curve", false)) {
                    curve = svc.systemCurve(res, added);
                }
                boolean flows = Json.bool(body, "flows", false);
                sendJson(ex, 200, ApiViews.solveJson(svc, res, flows, curve));
            }
            case "/api/optimize" -> {
                Map<String, Object> body = readBody(ex);
                int schemes = Json.i(body, "schemes", 4);
                OptimizationResult or = svc.optimize(schemes);
                cachedOptimization = or;
                sendJson(ex, 200, ApiViews.optimizationJson(svc, or));
            }
            case "/api/reverse" -> {
                Map<String, Object> body = readBody(ex);
                boolean withPlan = Json.bool(body, "withPlan", true);
                RegulationScheme best = null;
                if (withPlan) {
                    OptimizationResult or = cachedOptimization;
                    if (or == null) {
                        or = svc.optimize(4);
                        cachedOptimization = or;
                    }
                    best = or.best;
                }
                ReverseReport rr = svc.reverseDrill(best);
                sendJson(ex, 200, ApiViews.reverseJson(rr));
            }
            default -> sendJson(ex, 404, Map.of("error", "unknown api: " + path));
        }
    }

    private Map<String, Double> parseWindows(Map<String, Object> body) {
        List<VentilationService.WindowAreaInput> inputs = new ArrayList<>();
        List<Object> warr = Json.arr(body, "windows");
        if (warr != null) {
            for (Object o : warr) {
                @SuppressWarnings("unchecked")
                Map<String, Object> wm = (Map<String, Object>) o;
                double area = Json.d(wm, "openingAreaM2", Json.d(wm, "area", 0));
                inputs.add(new VentilationService.WindowAreaInput(Json.s(wm, "edgeId"), area));
            }
        }
        return svc.windowResistanceByArea(inputs);
    }

    private Map<String, Object> readBody(HttpExchange ex) throws IOException {
        byte[] bytes = ex.getRequestBody().readAllBytes();
        if (bytes.length == 0) {
            return new LinkedHashMap<>();
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        return Json.object(text);
    }

    private void serveDashboard(HttpExchange ex) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/web/index.html")) {
            byte[] html;
            if (in == null) {
                html = "<h1>dashboard resource missing</h1>".getBytes(StandardCharsets.UTF_8);
            } else {
                html = in.readAllBytes();
            }
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, html.length);
            ex.getResponseBody().write(html);
        }
    }

    static void sendJson(HttpExchange ex, int code, Object obj) throws IOException {
        byte[] bytes = Json.stringify(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    private static void addCors(HttpExchange ex) {
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }
}
