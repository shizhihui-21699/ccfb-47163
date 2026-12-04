import com.qingling.vent.calc.DemandCalculator;
import com.qingling.vent.io.MineJsonLoader;
import com.qingling.vent.model.*;
import com.qingling.vent.solver.NetworkSolver;

import java.nio.file.Path;
import java.util.List;

public class Scratch {
    public static void main(String[] args) throws Exception {
        MineNetwork net = MineJsonLoader.load(Path.of(args[0]));
        System.out.println("Mine: " + net.name + " nodes=" + net.nodes.size()
                + " edges=" + net.edges.size() + " fans=" + net.fans.size() + " faces=" + net.faces.size());
        NetworkSolver solver = new NetworkSolver(net);
        System.out.println("loops=" + solver.loopCount() + " refNode=" + solver.refNode());

        NetworkSolver.Options opt = solver.newOptions();
        long t = System.currentTimeMillis();
        SolveResult res = solver.solve(opt);
        System.out.printf("solve: converged=%s method=%s iter=%d ms=%d maxNodeBal=%.2e maxLoopRes=%.4f Pa%n",
                res.converged, res.method, res.iterations, res.elapsedMs,
                res.maxNodeBalance, res.maxLoopResidual);
        if (res.warning != null) System.out.println("warning: " + res.warning);

        for (SolveResult.FanPoint fp : res.fanPoints) {
            System.out.printf("  fan %-12s qSigned=%9.3f Q=%8.3f H=%9.1f eta=%.2f Pshaft=%8.1f kW reverse=%s%n",
                    fp.fanId, fp.qSigned, fp.q, fp.headPa, fp.efficiency, fp.shaftPowerKw, fp.reverse);
        }

        System.out.println("\nFace flows vs demand:");
        int deficit = 0;
        double sumReq = 0, sumFlow = 0;
        for (WorkingFace wf : net.faces) {
            FaceDemand d = DemandCalculator.compute(wf, net.config);
            double q = res.faceFlow(wf, net);
            sumReq += d.target; sumFlow += q;
            String mark = q >= d.target - 1e-6 ? "OK " : "DEF";
            if (q < d.target - 1e-6) deficit++;
            System.out.printf("  [%s] %-10s %-28s Q=%7.3f target=%7.3f (人%.2f 药%.2f 柴%.2f dom=%s)%n",
                    mark, wf.id, wf.name.length() > 26 ? wf.name.substring(0, 26) : wf.name,
                    q, d.target, d.qPerson, d.qBlast, d.qDiesel, d.dominant);
        }
        System.out.printf("deficit faces=%d / %d ; sum target=%.1f m3/s sum face flow=%.1f%n",
                deficit, net.faces.size(), sumReq, sumFlow);

        // top branches by flow
        System.out.println("\nTop 15 branches by |Q|:");
        Integer[] idx = new Integer[net.edges.size()];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        java.util.Arrays.sort(idx, (a, b) -> Double.compare(Math.abs(res.flows[b]), Math.abs(res.flows[a])));
        for (int i = 0; i < 15; i++) {
            int e = idx[i];
            Edge ed = net.edges.get(e);
            System.out.printf("  %-14s %-22s q=%9.2f R=%.5f type=%s%n", ed.id,
                    ed.name.length() > 22 ? ed.name.substring(0, 22) : ed.name,
                    res.flows[e], ed.r, ed.type);
        }

        // system curve scan + intersection
        Fan main = net.mainFan();
        double qstar = 0;
        for (var fp : res.fanPoints) if (fp.fanId.equals(main.id)) qstar = fp.q;
        double[] fracs = {0.6, 0.7, 0.8, 0.9, 1.0, 1.08, 1.16, 1.25, 1.35};
        double[] qs = new double[fracs.length];
        for (int i = 0; i < fracs.length; i++) qs[i] = fracs[i] * Math.abs(qstar);
        double[][] curve = solver.scanSystemCurve(res, opt.addedResistance, qs);
        System.out.println("\nSystem curve scan points=" + curve.length + ":");
        for (double[] p : curve) System.out.printf("  Q=%7.2f Hsys=%9.1f  Hfan=%9.1f%n",
                p[0], p[1], main.forward.head(p[0]));
        if (curve.length >= 2) {
            double[] inter = solver.intersectFanCurve(curve, main);
            System.out.printf("intersection (scan): Q=%.2f H=%.1f ; loop solver Q=%.2f H=%.1f%n",
                    inter[0], inter[1], Math.abs(qstar), main.forward.head(Math.abs(qstar)));
        }
        System.out.println("total wall ms=" + (System.currentTimeMillis() - t));
    }
}
