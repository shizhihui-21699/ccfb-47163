package com.qingling.vent.web;

import com.qingling.vent.model.Edge;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.Fan;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WindowPlacement;
import com.qingling.vent.model.WorkingFace;
import com.qingling.vent.service.ReverseReport;
import com.qingling.vent.service.VentilationService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把领域结果组装为 JSON 友好的 Map（配合 {@link com.qingling.vent.json.Json#stringify}）。
 */
public final class ApiViews {

    private ApiViews() {
    }

    public static Map<String, Object> mineJson(VentilationService svc) {
        MineNetwork net = svc.network();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("name", net.name);
        root.put("code", net.code);
        root.put("description", net.description);

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("personM3MinPerPerson", net.config.personM3MinPerPerson);
        cfg.put("blastCoeff", net.config.blastCoeff);
        cfg.put("dieselM3MinPerKw", net.config.dieselM3MinPerKw);
        cfg.put("safetyFactor", net.config.safetyFactor);
        cfg.put("windowK", net.config.windowK);
        cfg.put("windowMinArea", net.config.windowMinArea);
        cfg.put("windowMaxArea", net.config.windowMaxArea);
        cfg.put("airDensity", net.config.airDensity);
        root.put("config", cfg);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("nodes", net.nodes.size());
        counts.put("edges", net.edges.size());
        counts.put("fans", net.fans.size());
        counts.put("faces", net.faces.size());
        counts.put("regulableEdges", net.edges.stream().filter(e -> e.regulable).count());
        root.put("counts", counts);

        List<Object> nodes = new ArrayList<>();
        for (var n : net.nodes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.id);
            m.put("name", n.name);
            m.put("kind", n.kind);
            m.put("elevation", n.elevation);
            m.put("x", n.x);
            m.put("y", n.y);
            nodes.add(m);
        }
        root.put("nodes", nodes);

        List<Object> edges = new ArrayList<>();
        for (Edge e : net.edges) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id);
            m.put("name", e.name);
            m.put("from", e.from);
            m.put("to", e.to);
            m.put("type", e.type);
            m.put("r", e.r);
            m.put("lengthM", e.lengthM);
            m.put("areaM2", e.areaM2);
            m.put("regulable", e.regulable);
            if (e.faceId != null) {
                m.put("faceId", e.faceId);
            }
            m.put("x1", e.x1);
            m.put("y1", e.y1);
            m.put("x2", e.x2);
            m.put("y2", e.y2);
            edges.add(m);
        }
        root.put("edges", edges);

        List<Object> fans = new ArrayList<>();
        for (Fan f : net.fans) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", f.id);
            m.put("name", f.name);
            m.put("edgeId", f.edgeId);
            m.put("motorPowerKw", f.motorPowerKw);
            Map<String, Object> c = curveJson(f.forward);
            m.put("curve", c);
            fans.add(m);
        }
        root.put("fans", fans);

        List<Object> faces = new ArrayList<>();
        for (WorkingFace wf : net.faces) {
            FaceDemand d = svc.demandOf(wf.id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", wf.id);
            m.put("name", wf.name);
            m.put("edgeId", wf.edgeId);
            m.put("kind", wf.kind);
            m.put("workers", wf.workers);
            m.put("blastKg", wf.blastKg);
            m.put("blastVentMinutes", wf.blastVentMinutes);
            m.put("dieselKw", wf.dieselKw);
            if (d != null) {
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("qPersonM3s", d.qPerson);
                dm.put("qBlastM3s", d.qBlast);
                dm.put("qDieselM3s", d.qDiesel);
                dm.put("requiredM3s", d.required);
                dm.put("targetM3s", d.target);
                dm.put("dominant", d.dominant);
                m.put("demand", dm);
            }
            faces.add(m);
        }
        root.put("faces", faces);
        return root;
    }

    public static Map<String, Object> solveJson(VentilationService svc, SolveResult res,
                                               boolean includeFlows,
                                               VentilationService.SystemCurveData curve) {
        MineNetwork net = svc.network();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("converged", res.converged);
        root.put("method", res.method);
        root.put("iterations", res.iterations);
        root.put("elapsedMs", res.elapsedMs);
        root.put("reverseMode", res.reverseMode);
        root.put("loopCount", res.loopCount);
        root.put("maxNodeBalance", res.maxNodeBalance);
        root.put("maxLoopResidualPa", res.maxLoopResidual);
        if (res.warning != null) {
            root.put("warning", res.warning);
        }

        List<Object> fanPoints = new ArrayList<>();
        for (SolveResult.FanPoint fp : res.fanPoints) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fanId", fp.fanId);
            m.put("fanName", fp.fanName);
            m.put("edgeId", fp.edgeId);
            m.put("qSigned", fp.qSigned);
            m.put("flowM3s", fp.q);
            m.put("headPa", fp.headPa);
            m.put("efficiency", fp.efficiency);
            m.put("airPowerKw", fp.airPowerKw);
            m.put("shaftPowerKw", fp.shaftPowerKw);
            m.put("reverse", fp.reverse);
            fanPoints.add(m);
        }
        root.put("fanPoints", fanPoints);
        root.put("mainFanShaftPowerKw", res.mainFanShaftPowerKw(net));
        root.put("totalShaftPowerKw", res.totalShaftPowerKw());

        List<Object> faceStatus = new ArrayList<>();
        int ok = 0;
        for (WorkingFace wf : net.faces) {
            FaceDemand d = svc.demandOf(wf.id);
            double q = res.faceFlow(wf, net);
            boolean met = d == null || q >= d.target - 1e-4;
            if (met) {
                ok++;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("faceId", wf.id);
            m.put("name", wf.name);
            m.put("kind", wf.kind);
            m.put("edgeId", wf.edgeId);
            m.put("flowM3s", q);
            if (d != null) {
                m.put("requiredM3s", d.required);
                m.put("targetM3s", d.target);
                m.put("dominant", d.dominant);
                m.put("margin", q - d.target);
            }
            m.put("met", met);
            faceStatus.add(m);
        }
        root.put("faces", faceStatus);
        root.put("faceMetCount", ok);
        root.put("faceTotalCount", net.faces.size());

        if (includeFlows) {
            List<Object> flows = new ArrayList<>();
            for (int i = 0; i < net.edges.size(); i++) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("edgeId", net.edges.get(i).id);
                m.put("q", res.flows[i]);
                flows.add(m);
            }
            root.put("flows", flows);
        }

        if (curve != null) {
            Map<String, Object> cm = new LinkedHashMap<>();
            List<Object> pts = new ArrayList<>();
            Fan main = net.mainFan();
            for (double[] p : curve.points()) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("q", p[0]);
                pm.put("sysHeadPa", p[1]);
                pm.put("fanHeadPa", main.forward.head(p[0]));
                pts.add(pm);
            }
            cm.put("points", pts);
            if (curve.intersection() != null) {
                Map<String, Object> im = new LinkedHashMap<>();
                im.put("q", curve.intersection()[0]);
                im.put("headPa", curve.intersection()[1]);
                cm.put("intersection", im);
            }
            root.put("systemCurve", cm);
        }
        return root;
    }

    public static Map<String, Object> optimizationJson(VentilationService svc, OptimizationResult or) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("elapsedMs", or.elapsedMs);
        root.put("note", or.note);
        root.put("baseline", solveJson(svc, or.baseline, false, null));
        List<Object> schemes = new ArrayList<>();
        for (RegulationScheme s : or.schemes) {
            schemes.add(schemeJson(s));
        }
        root.put("schemes", schemes);
        root.put("bestPolicy", or.best == null ? null : or.best.policy);
        return root;
    }

    public static Map<String, Object> schemeJson(RegulationScheme s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("policy", s.policy);
        m.put("description", s.description);
        m.put("feasible", s.feasible);
        m.put("windowCount", s.windowCount());
        m.put("mainFanPowerKw", s.mainFanPowerKw);
        m.put("totalFanPowerKw", s.totalFanPowerKw);
        m.put("powerDeltaKw", s.powerDeltaKw);
        m.put("totalAddedResistance", s.totalAddedResistance);
        m.put("unmet", s.unmet);

        List<Object> wins = new ArrayList<>();
        for (WindowPlacement w : s.windows) {
            Map<String, Object> wm = new LinkedHashMap<>();
            wm.put("edgeId", w.edgeId);
            wm.put("edgeName", w.edgeName);
            wm.put("edgeType", w.edgeType);
            wm.put("openingAreaM2", w.openingAreaM2);
            wm.put("addedResistance", w.addedResistance);
            wm.put("baseResistance", w.baseResistance);
            wins.add(wm);
        }
        m.put("windows", wins);

        if (s.solved != null) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("converged", s.solved.converged);
            sm.put("maxLoopResidualPa", s.solved.maxLoopResidual);
            sm.put("maxNodeBalance", s.solved.maxNodeBalance);
            List<Object> faces = new ArrayList<>();
            // 工作面达标明细由调用方（service 层）补充；这里给风机点
            for (SolveResult.FanPoint fp : s.solved.fanPoints) {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("fanId", fp.fanId);
                fm.put("flowM3s", fp.q);
                fm.put("headPa", fp.headPa);
                fm.put("shaftPowerKw", fp.shaftPowerKw);
                faces.add(fm);
            }
            sm.put("fanPoints", faces);
            m.put("solved", sm);
        }
        // 诊断只返回关键行，避免响应过大
        List<String> diag = s.diagnostics;
        m.put("diagnostics", diag.size() > 60 ? diag.subList(0, 60) : diag);
        return m;
    }

    public static Map<String, Object> reverseJson(ReverseReport rr) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("converged", rr.converged);
        root.put("iterations", rr.iterations);
        root.put("maxLoopResidualPa", rr.maxLoopResidual);
        Map<String, Object> stat = new LinkedHashMap<>();
        stat.put("countedBranches", rr.countedBranches);
        stat.put("flippedBranches", rr.flippedBranches);
        stat.put("reversalFraction", rr.reversalFraction);
        stat.put("medianMagnitudeRatio", rr.medianMagnitudeRatio);
        root.put("reversal", stat);

        Map<String, Object> fwd = new LinkedHashMap<>();
        fwd.put("mainFlowM3s", rr.mainForwardQ);
        fwd.put("mainHeadPa", rr.mainForwardH);
        fwd.put("mainShaftPowerKw", rr.mainForwardPowerKw);
        root.put("forward", fwd);

        Map<String, Object> rev = new LinkedHashMap<>();
        rev.put("mainFlowM3s", rr.mainReverseQ);
        rev.put("mainHeadPa", rr.mainReverseH);
        rev.put("mainShaftPowerKw", rr.mainReversePowerKw);
        root.put("reverseClean", rev);

        Map<String, Object> revPlan = new LinkedHashMap<>();
        revPlan.put("converged", rr.reverseWithPlan.converged);
        revPlan.put("mainFanShaftPowerKw", rr.reverseWithPlan.totalShaftPowerKw());
        root.put("reverseWithPlan", revPlan);
        return root;
    }

    private static Map<String, Object> curveJson(com.qingling.vent.model.FanCurve c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("c0", c.c0);
        m.put("c1", c.c1);
        m.put("c2", c.c2);
        m.put("qMin", c.qMin);
        m.put("qMax", c.qMax);
        return m;
    }
}
