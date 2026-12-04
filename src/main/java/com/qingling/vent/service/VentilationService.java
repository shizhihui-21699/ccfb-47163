package com.qingling.vent.service;

import com.qingling.vent.calc.DemandCalculator;
import com.qingling.vent.io.MineJsonLoader;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.Fan;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WindowPlacement;
import com.qingling.vent.regulation.WindowOptimizer;
import com.qingling.vent.solver.NetworkSolver;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 通风解算服务门面：加载矿井数据、提供基线解算、风窗工况解算、调风优化与反风演习。
 * CLI 与 HTTP 层都只依赖本类，便于嵌入其他 Java 系统（Spring/Quarkus 等可直接调用）。
 */
public final class VentilationService {

    private final MineNetwork net;
    private final NetworkSolver solver;
    private final List<FaceDemand> demands;
    private final WindowOptimizer optimizer;

    private SolveResult baselineCache;

    public VentilationService(MineNetwork net) {
        this.net = net;
        this.solver = new NetworkSolver(net);
        this.demands = new ArrayList<>();
        for (var wf : net.faces) {
            demands.add(DemandCalculator.compute(wf, net.config));
        }
        this.optimizer = new WindowOptimizer(net, solver);
    }

    public static VentilationService loadFile(Path path) throws IOException {
        return new VentilationService(MineJsonLoader.load(path));
    }

    public static VentilationService loadClasspath(String resource) throws IOException {
        return new VentilationService(MineJsonLoader.loadClasspath(resource));
    }

    public MineNetwork network() {
        return net;
    }

    public NetworkSolver solver() {
        return solver;
    }

    public List<FaceDemand> demands() {
        return demands;
    }

    public FaceDemand demandOf(String faceId) {
        for (FaceDemand d : demands) {
            if (d.faceId.equals(faceId)) {
                return d;
            }
        }
        return null;
    }

    /** 无调节基线解算（带缓存）。 */
    public SolveResult baseline() {
        if (baselineCache == null) {
            baselineCache = solve(false, Map.of());
        }
        return baselineCache;
    }

    /**
     * 通用解算。
     *
     * @param reverseMode     是否反风工况
     * @param addedResistance edgeId -> 风窗附加风阻
     */
    public SolveResult solve(boolean reverseMode, Map<String, Double> addedResistance) {
        NetworkSolver.Options opt = solver.newOptions();
        opt.reverseMode = reverseMode;
        opt.addedResistance = addedResistance == null ? new HashMap<>() : new HashMap<>(addedResistance);
        return solver.solve(opt);
    }

    /** 按风窗开口面积（m²）构造附加风阻图。 */
    public Map<String, Double> windowResistanceByArea(List<WindowAreaInput> windows) {
        var wf = new com.qingling.vent.regulation.WindowFormula(net.config);
        Map<String, Double> map = new HashMap<>();
        if (windows != null) {
            for (WindowAreaInput w : windows) {
                map.put(w.edgeId, wf.resistanceOfArea(w.openingAreaM2));
            }
        }
        return map;
    }

    public record WindowAreaInput(String edgeId, double openingAreaM2) {
    }

    /** 运行调风优化，返回多套方案（按主扇功率排序）。 */
    public OptimizationResult optimize(int schemeCount) {
        WindowOptimizer.Config cfg = new WindowOptimizer.Config();
        cfg.schemeCount = schemeCount <= 0 ? 4 : Math.min(schemeCount, 4);
        return optimizer.optimize(cfg);
    }

    /** 主扇特性曲线 × 网络总阻力曲线扫描与交点（正向、指定风窗图）。 */
    public SystemCurveData systemCurve(SolveResult base, Map<String, Double> added) {
        Fan main = net.mainFan();
        SolveResult.FanPoint mp = mainPoint(base, main.id);
        double qStar = mp == null ? 150.0 : Math.abs(mp.qSigned);
        double[] fracs = {0.60, 0.70, 0.80, 0.90, 0.97, 1.0, 1.06, 1.14, 1.22, 1.32};
        double[] qs = new double[fracs.length];
        for (int i = 0; i < fracs.length; i++) {
            qs[i] = fracs[i] * qStar;
        }
        double[][] points = solver.scanSystemCurve(base, added == null ? Map.of() : added, qs);
        double[] inter = solver.intersectFanCurve(points, main);
        return new SystemCurveData(points, inter, qStar);
    }

    public record SystemCurveData(double[][] points, double[] intersection, double baseQ) {
    }

    /**
     * 反风演习解算：正向基线、无窗反风、带推荐方案反风，并统计风流整体反转程度。
     */
    public ReverseReport reverseDrill(RegulationScheme plan) {
        SolveResult fwd = baseline();
        SolveResult revClean = solve(true, Map.of());

        Map<String, Double> planR = new HashMap<>();
        if (plan != null) {
            for (WindowPlacement w : plan.windows) {
                planR.put(w.edgeId, w.addedResistance);
            }
        }
        SolveResult revPlan = solve(true, planR);

        int counted = 0;
        int flipped = 0;
        List<Double> ratios = new ArrayList<>();
        for (int e = 0; e < net.edges.size(); e++) {
            double qf = fwd.flows[e];
            double qr = revClean.flows[e];
            if (Math.abs(qf) < 0.5) {
                continue;
            }
            counted++;
            if (qf * qr < 0) {
                flipped++;
            }
            ratios.add(Math.abs(qr) / Math.abs(qf));
        }
        ratios.sort(Double::compare);
        double median = ratios.isEmpty() ? 0 : ratios.get(ratios.size() / 2);
        double frac = counted == 0 ? 0 : (double) flipped / counted;

        Fan main = net.mainFan();
        SolveResult.FanPoint fpF = mainPoint(fwd, main.id);
        SolveResult.FanPoint fpR = mainPoint(revClean, main.id);

        boolean converged = fwd.converged && revClean.converged && revPlan.converged;
        int iters = fwd.iterations + revClean.iterations + revPlan.iterations;
        double maxRes = Math.max(fwd.maxLoopResidual,
                Math.max(revClean.maxLoopResidual, revPlan.maxLoopResidual));

        return new ReverseReport(
                converged, iters, maxRes, fwd, revClean, revPlan,
                counted, flipped, frac, median,
                fpF == null ? 0 : fpF.q, fpF == null ? 0 : fpF.headPa, fpF == null ? 0 : fpF.shaftPowerKw,
                fpR == null ? 0 : fpR.q, fpR == null ? 0 : fpR.headPa, fpR == null ? 0 : fpR.shaftPowerKw);
    }

    public SolveResult.FanPoint mainPoint(SolveResult res, String fanId) {
        for (SolveResult.FanPoint fp : res.fanPoints) {
            if (fp.fanId.equals(fanId)) {
                return fp;
            }
        }
        return res.fanPoints.isEmpty() ? null : res.fanPoints.get(0);
    }
}
