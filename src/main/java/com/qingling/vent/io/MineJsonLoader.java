package com.qingling.vent.io;

import com.qingling.vent.json.Json;
import com.qingling.vent.model.DemandConfig;
import com.qingling.vent.model.Edge;
import com.qingling.vent.model.Fan;
import com.qingling.vent.model.FanCurve;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.Node;
import com.qingling.vent.model.WorkingFace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 从 JSON 文件加载矿井网络。JSON 结构见 data/qingling-mine.json（由 tools/generate_mine.py 生成）。
 */
public final class MineJsonLoader {

    private MineJsonLoader() {
    }

    public static MineNetwork load(Path path) throws IOException {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return fromJson(Json.object(text));
    }

    public static MineNetwork loadClasspath(String resource) throws IOException {
        try (var in = MineJsonLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Classpath resource not found: " + resource);
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return fromJson(Json.object(text));
        }
    }

    public static MineNetwork fromJson(Map<String, Object> root) {
        Map<String, Object> meta = Json.obj(root, "meta");
        String name = meta != null ? Json.s(meta, "name") : "未命名矿井";
        String code = meta != null ? Json.s(meta, "code") : "MINE";
        String desc = meta != null ? Json.s(meta, "description") : "";

        DemandConfig cfg = parseConfig(meta);
        MineNetwork net = new MineNetwork(name, code, desc, cfg);

        for (Map<String, Object> nm : Json.objects(root, "nodes")) {
            net.addNode(new Node(
                    Json.s(nm, "id"),
                    Json.s(nm, "name"),
                    Json.s(nm, "kind"),
                    Json.d(nm, "elevation", 0),
                    Json.d(nm, "x", 0),
                    Json.d(nm, "y", 0)));
        }

        for (Map<String, Object> em : Json.objects(root, "edges")) {
            String id = Json.s(em, "id");
            String from = Json.s(em, "from");
            String to = Json.s(em, "to");
            double x1 = 0, y1 = 0, x2 = 0, y2 = 0;
            Node nf = net.node(from);
            Node nt = net.node(to);
            if (nf != null) {
                x1 = nf.x;
                y1 = nf.y;
            }
            if (nt != null) {
                x2 = nt.x;
                y2 = nt.y;
            }
            net.addEdge(new Edge(
                    id,
                    Json.s(em, "name"),
                    from, to,
                    Json.s(em, "type", "roadway"),
                    Json.d(em, "r"),
                    Json.d(em, "length", 0),
                    Json.d(em, "area", 10),
                    Json.bool(em, "regulable", false),
                    Json.s(em, "faceId"),
                    x1, y1, x2, y2));
        }

        for (Map<String, Object> fm : Json.objects(root, "fans")) {
            Map<String, Object> fc = Json.obj(fm, "curve");
            FanCurve forward = parseCurve(fc);
            FanCurve reverse = null;
            Map<String, Object> rc = Json.obj(fm, "reverseCurve");
            if (rc != null) {
                reverse = parseCurve(rc);
            }
            net.addFan(new Fan(
                    Json.s(fm, "id"),
                    Json.s(fm, "name"),
                    Json.s(fm, "edgeId"),
                    forward,
                    reverse,
                    Json.d(fm, "motorPowerKw", 0)));
        }

        for (Map<String, Object> fm : Json.objects(root, "faces")) {
            net.addFace(new WorkingFace(
                    Json.s(fm, "id"),
                    Json.s(fm, "name"),
                    Json.s(fm, "edgeId"),
                    Json.s(fm, "kind", "stope"),
                    Json.i(fm, "workers", 0),
                    Json.d(fm, "blastKg", 0),
                    Json.d(fm, "blastVentMinutes", 25),
                    Json.d(fm, "dieselKw", 0)));
        }

        validate(net);
        return net;
    }

    private static DemandConfig parseConfig(Map<String, Object> meta) {
        double person = 4.0, blast = 25.0, diesel = 3.6, safety = 1.0;
        double winK = 1.0, winMin = 0.25, winMax = 6.0, rho = 1.2;
        if (meta != null) {
            Map<String, Object> d = Json.obj(meta, "demand");
            if (d != null) {
                person = Json.d(d, "personM3MinPerPerson", person);
                blast = Json.d(d, "blastCoeff", blast);
                diesel = Json.d(d, "dieselM3MinPerKw", diesel);
                safety = Json.d(d, "safetyFactor", safety);
            }
            Map<String, Object> w = Json.obj(meta, "window");
            if (w != null) {
                winK = Json.d(w, "k", winK);
                winMin = Json.d(w, "minArea", winMin);
                winMax = Json.d(w, "maxArea", winMax);
            }
            rho = Json.d(meta, "airDensity", rho);
        }
        return new DemandConfig(person, blast, diesel, safety, winK, winMin, winMax, rho);
    }

    private static FanCurve parseCurve(Map<String, Object> c) {
        if (c == null) {
            throw new IllegalArgumentException("Fan curve missing");
        }
        // 支持两种写法：{"coeffs":[c0,c1,c2]} 或直接 c0/c1/c2
        double c0, c1, c2;
        var coeffs = Json.arr(c, "coeffs");
        if (coeffs != null && coeffs.size() >= 3) {
            c0 = ((Number) coeffs.get(0)).doubleValue();
            c1 = ((Number) coeffs.get(1)).doubleValue();
            c2 = ((Number) coeffs.get(2)).doubleValue();
        } else {
            c0 = Json.d(c, "c0");
            c1 = Json.d(c, "c1");
            c2 = Json.d(c, "c2");
        }
        double eta = Json.d(c, "eta", 0.78);
        double e0 = Json.d(c, "e0", eta);
        double e1 = Json.d(c, "e1", 0.0);
        double e2 = Json.d(c, "e2", 0.0);
        double qMin = Json.d(c, "qMin", 0.0);
        double qMax = Json.d(c, "qMax", 300.0);
        return new FanCurve(c0, c1, c2, e0, e1, e2, qMin, qMax);
    }

    private static void validate(MineNetwork net) {
        for (Edge e : net.edges) {
            if (net.node(e.from) == null || net.node(e.to) == null) {
                throw new IllegalArgumentException("Edge " + e.id + " references missing node");
            }
            if (e.r < 0) {
                throw new IllegalArgumentException("Edge " + e.id + " has negative resistance");
            }
        }
        for (Fan f : net.fans) {
            if (net.edge(f.edgeId) == null) {
                throw new IllegalArgumentException("Fan " + f.id + " references missing edge " + f.edgeId);
            }
        }
        for (WorkingFace wf : net.faces) {
            if (net.edge(wf.edgeId) == null) {
                throw new IllegalArgumentException("Face " + wf.id + " references missing edge " + wf.edgeId);
            }
        }
    }
}
