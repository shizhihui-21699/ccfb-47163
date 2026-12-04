import com.qingling.vent.io.MineJsonLoader;
import com.qingling.vent.model.*;
import com.qingling.vent.solver.NetworkSolver;

import java.nio.file.Path;
import java.util.*;

public class Debug2 {
    public static void main(String[] args) throws Exception {
        MineNetwork net = MineJsonLoader.load(Path.of(args[0]));
        NetworkSolver solver = new NetworkSolver(net);
        SolveResult base = solver.solve(solver.newOptions());

        String faceId = args.length > 1 ? args[1] : "F_ST_0_3";
        WorkingFace face = net.face(faceId);
        int fe = net.edgeIndex(face.edgeId);
        System.out.printf("target face %s edge %s q=%.3f%n", faceId, face.edgeId, base.flows[fe]);

        int[] targets = {fe};
        double[][] S = solver.sensitivityMatrix(base, targets, new HashMap<>());
        List<int[]> rank = new ArrayList<>();
        for (int e = 0; e < net.edges.size(); e++) rank.add(new int[]{e});
        rank.sort((a, b) -> Double.compare(Math.abs(S[0][b[0]]), Math.abs(S[0][a[0]])));
        System.out.println("Top 25 |dQface/dR_e|:");
        for (int i = 0; i < 25; i++) {
            int e = rank.get(i)[0];
            Edge ed = net.edges.get(e);
            System.out.printf("  %-14s %-16s g=%9.4f qE=%8.2f R=%.5f reg=%s%n",
                    ed.id, ed.type, S[0][e], base.flows[e], ed.r, ed.regulable);
        }

        // 单窗实验：对指定边加 Rw，观察目标面与主扇
        String[] experiments = {
                "E_CONN_W_L0", "E_CONN_E_L0", "E_CONN_W_L1", "E_CONN_E_L1",
                "E_XC_L0_B0", "E_RS_L0_B0", "E_XC_L0_B5", "E_RS_L0_B5",
                "E_HAUL_L0_3", "E_RET_L0_4", "E_ST_RET_L0", "E_ST_AUX_L0",
                "E_RS_L0_B2", "E_RS_L0_B3", "E_XC_L0_B3"
        };
        double[] rws = {1.0, 4.0, 10.0};
        for (String eid : experiments) {
            int e = net.edgeIndex(eid);
            if (e < 0) { System.out.println("missing " + eid); continue; }
            StringBuilder sb = new StringBuilder();
            for (double rw : rws) {
                Map<String, Double> m = new HashMap<>();
                m.put(eid, rw);
                NetworkSolver.Options o = solver.newOptions();
                o.addedResistance = m;
                o.initialFlows = base.flows;
                SolveResult r = solver.solve(o);
                double qf = r.flows[fe];
                SolveResult.FanPoint mp = null;
                for (var fp : r.fanPoints) if (fp.fanId.equals(net.mainFan().id)) mp = fp;
                sb.append(String.format(" Rw=%4.1f: Qf=%6.2f Qmain=%6.1f P=%.0f |",
                        rw, Math.abs(qf), mp.q, mp.shaftPowerKw));
            }
            System.out.printf("EXP %-14s %-16s %s%n", eid, net.edge(eid).type, sb);
        }

        // 打印 L0 梯级所有支路流量与压力
        System.out.println("\nL0 ladder flows/pressures:");
        for (Edge ed : net.edges) {
            if (ed.id.contains("L0") && (ed.type.contains("haul") || ed.type.contains("return")
                    || ed.type.equals("connector") || ed.type.contains("crosscut")
                    || ed.type.contains("stope") || ed.type.contains("cut") || ed.type.contains("raise"))) {
                int e = net.edgeIndex(ed.id);
                System.out.printf("  %-14s %-14s q=%9.3f pFrom=%9.1f pTo=%9.1f%n",
                        ed.id, ed.type, base.flows[e],
                        base.pressures[net.nodeIndex(ed.from)], base.pressures[net.nodeIndex(ed.to)]);
            }
        }
    }
}
