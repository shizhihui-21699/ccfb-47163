package com.mine.vent.io;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FaceRequirement;
import com.mine.vent.model.FanCurve;
import com.mine.vent.model.MineData;
import com.mine.vent.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** MineData 的 JSON 装载与序列化。报文示例见 data/mine-sample.json。 */
public final class MineDataLoader {

    private MineDataLoader() {}

    public static MineData fromJson(String json) {
        Map<String, Object> root = Json.parseObject(json);
        MineData m = new MineData();
        m.mineName = Json.str(root, "mineName", "未命名矿井");
        m.nodeCount = Json.integer(root, "nodeCount", 0);
        m.airDensity = Json.dbl(root, "airDensity", 1.2);

        for (Map<String, Object> bm : Json.objList(root, "branches")) {
            Branch b = new Branch();
            b.id = Json.str(bm, "id", null);
            b.u = Json.integer(bm, "u", -1);
            b.v = Json.integer(bm, "v", -1);
            b.r = Json.dbl(bm, "r", 0);
            b.area = Json.dbl(bm, "area", 8.0);
            b.name = Json.str(bm, "name", b.id);
            b.fanId = bm.containsKey("fanId") && bm.get("fanId") != null
                    ? Json.str(bm, "fanId", null) : null;
            b.faceId = bm.containsKey("faceId") && bm.get("faceId") != null
                    ? Json.str(bm, "faceId", null) : null;
            m.branches.add(b);
        }

        for (Map<String, Object> fm : Json.normalizeList(root, "fans", "id")) {
            String id = Json.str(fm, "id", null);
            FanCurve f;
            if (Json.bool(fm, "polynomial", true)) {
                f = FanCurve.poly(id, Json.str(fm, "name", id),
                        Json.dbl(fm, "a0", 0), Json.dbl(fm, "a1", 0), Json.dbl(fm, "a2", 0));
            } else {
                List<double[]> pts = new ArrayList<>();
                for (Map<String, Object> pm : Json.normalizeList(fm, "points", "q")) {
                    pts.add(new double[]{Json.dbl(pm, "q", 0), Json.dbl(pm, "h", 0)});
                }
                f = FanCurve.table(id, Json.str(fm, "name", id), pts);
            }
            f.ratedQ = Json.dbl(fm, "ratedQ", f.ratedQ);
            f.ratedH = Json.dbl(fm, "ratedH", f.ratedH);
            f.reversed = Json.bool(fm, "reversed", false);
            m.fans.put(id, f);
        }

        for (Map<String, Object> rm : Json.normalizeList(root, "faces", "faceId")) {
            String id = Json.str(rm, "faceId", Json.str(rm, "id", null));
            FaceRequirement r = new FaceRequirement();
            r.faceId = id;
            r.name = Json.str(rm, "name", id);
            r.workers = Json.integer(rm, "workers", 0);
            r.explosiveKg = Json.dbl(rm, "explosiveKg", 0);
            r.dieselKw = Json.dbl(rm, "dieselKw", 0);
            r.perWorkerM3Min = Json.dbl(rm, "perWorkerM3Min", r.perWorkerM3Min);
            r.explosiveCoef = Json.dbl(rm, "explosiveCoef", r.explosiveCoef);
            r.perDieselM3Min = Json.dbl(rm, "perDieselM3Min", r.perDieselM3Min);
            r.reserveFactor = Json.dbl(rm, "reserveFactor", r.reserveFactor);
            r.minVelocity = Json.dbl(rm, "minVelocity", r.minVelocity);
            r.maxVelocity = Json.dbl(rm, "maxVelocity", r.maxVelocity);
            m.faces.put(id, r);
        }
        m.validate();
        return m;
    }

    public static Map<String, Object> toMap(MineData m) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("mineName", m.mineName);
        root.put("nodeCount", m.nodeCount);
        root.put("airDensity", m.airDensity);

        List<Map<String, Object>> bs = new ArrayList<>();
        for (Branch b : m.branches) {
            Map<String, Object> bm = new LinkedHashMap<>();
            bm.put("id", b.id);
            bm.put("u", b.u);
            bm.put("v", b.v);
            bm.put("r", b.r);
            bm.put("area", b.area);
            bm.put("name", b.name);
            if (b.fanId != null) bm.put("fanId", b.fanId);
            if (b.faceId != null) bm.put("faceId", b.faceId);
            bs.add(bm);
        }
        root.put("branches", bs);

        List<Map<String, Object>> fs = new ArrayList<>();
        for (FanCurve f : m.fans.values()) {
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("id", f.id);
            fm.put("name", f.name);
            fm.put("polynomial", f.polynomial);
            if (f.polynomial) {
                fm.put("a0", f.a0);
                fm.put("a1", f.a1);
                fm.put("a2", f.a2);
            } else {
                List<Map<String, Object>> pts = new ArrayList<>();
                for (double[] p : f.points) {
                    Map<String, Object> pm = new LinkedHashMap<>();
                    pm.put("q", p[0]);
                    pm.put("h", p[1]);
                    pts.add(pm);
                }
                fm.put("points", pts);
            }
            fm.put("ratedQ", f.ratedQ);
            fm.put("ratedH", f.ratedH);
            fm.put("reversed", f.reversed);
            fs.add(fm);
        }
        root.put("fans", fs);

        List<Map<String, Object>> rs = new ArrayList<>();
        for (FaceRequirement r : m.faces.values()) {
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("id", r.faceId);
            rm.put("name", r.name);
            rm.put("workers", r.workers);
            rm.put("explosiveKg", r.explosiveKg);
            rm.put("dieselKw", r.dieselKw);
            rm.put("perWorkerM3Min", r.perWorkerM3Min);
            rm.put("explosiveCoef", r.explosiveCoef);
            rm.put("perDieselM3Min", r.perDieselM3Min);
            rm.put("reserveFactor", r.reserveFactor);
            rm.put("minVelocity", r.minVelocity);
            rm.put("maxVelocity", r.maxVelocity);
            rs.add(rm);
        }
        root.put("faces", rs);
        return root;
    }

    public static String toJson(MineData m) {
        return Json.writePretty(toMap(m));
    }
}
