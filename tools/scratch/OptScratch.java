import com.qingling.vent.calc.DemandCalculator;
import com.qingling.vent.io.MineJsonLoader;
import com.qingling.vent.model.*;
import com.qingling.vent.regulation.WindowOptimizer;
import com.qingling.vent.solver.NetworkSolver;

import java.nio.file.Path;

public class OptScratch {
    public static void main(String[] args) throws Exception {
        MineNetwork net = MineJsonLoader.load(Path.of(args[0]));
        NetworkSolver solver = new NetworkSolver(net);

        SolveResult base = solver.solve(solver.newOptions());
        SolveResult.FanPoint main = null;
        for (var fp : base.fanPoints) if (fp.fanId.equals(net.mainFan().id)) main = fp;
        System.out.printf("BASELINE main fan Q=%.1f H=%.0f Pshaft=%.1f kW; converged=%s%n",
                main.q, main.headPa, main.shaftPowerKw, base.converged);
        int def = 0;
        for (WorkingFace wf : net.faces) {
            FaceDemand d = DemandCalculator.compute(wf, net.config);
            double q = base.faceFlow(wf, net);
            if (q < d.target - 1e-4) def++;
        }
        System.out.println("baseline deficit faces=" + def);

        WindowOptimizer opt = new WindowOptimizer(net, solver);
        WindowOptimizer.Config cfg = new WindowOptimizer.Config();
        cfg.schemeCount = 4;
        long t0 = System.currentTimeMillis();
        OptimizationResult or = opt.optimize(cfg);
        System.out.println("optimize elapsed=" + or.elapsedMs + " ms (wall " + (System.currentTimeMillis()-t0) + ")");
        System.out.println("note: " + or.note);

        for (RegulationScheme s : or.schemes) {
            System.out.printf("%n=== scheme %-9s feasible=%s windows=%d Pmain=%6.1f kW delta=%+6.1f totalR=%.2f%n",
                    s.policy, s.feasible, s.windowCount(), s.mainFanPowerKw, s.powerDeltaKw, s.totalAddedResistance);
            if (!s.feasible) {
                System.out.println("  unmet: " + s.unmet);
            }
            for (WindowPlacement w : s.windows) {
                System.out.printf("  WIN %-14s area=%5.2f m2  Rw=%7.3f  (baseR=%.4f) %s%n",
                        w.edgeId, w.openingAreaM2, w.addedResistance, w.baseResistance, w.edgeName);
            }
            // verify every face
            int bad = 0;
            for (WorkingFace wf : net.faces) {
                FaceDemand d = DemandCalculator.compute(wf, net.config);
                double q = s.solved.faceFlow(wf, net);
                if (q < d.target - 1e-4) {
                    bad++;
                    System.out.printf("  STILL DEF %s q=%.2f target=%.2f%n", wf.id, q, d.target);
                }
            }
            System.out.println("  post-check bad faces=" + bad + " maxLoopRes=" + String.format("%.1e", s.solved.maxLoopResidual));
            if (!s.feasible) {
                System.out.println("  -- diagnostics (first 14 / last 8) --");
                var diag = s.diagnostics;
                for (int i = 0; i < Math.min(14, diag.size()); i++) System.out.println("    " + diag.get(i));
                if (diag.size() > 22) {
                    System.out.println("    ...");
                    for (int i = Math.max(14, diag.size() - 8); i < diag.size(); i++) System.out.println("    " + diag.get(i));
                }
            }
        }
    }
}
