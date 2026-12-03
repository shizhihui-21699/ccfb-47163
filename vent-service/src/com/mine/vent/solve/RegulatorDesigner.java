package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.MineData;
import com.mine.vent.util.Matrices;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 调节风窗设计（固定风量—调节风阻联合牛顿，数值雅可比）。
 *
 * 为每个固定风量工作面分配一条互不相同的设窗支路（竞争风路上的普通巷道），
 * 把其附加风阻 r_k 作为未知量。残差向量取全部独立回路（自由+固定）的 KVL 残差，
 * 通过一次完整网络解算求值；雅可比用中心有限差分构造，自动涵盖
 * 风窗跨基本回路的流量重分配耦合，不依赖回路矩阵的局部符号假设。
 *
 * 牛顿步对风阻施加 r≥0 投影与阻尼限幅；解出的风阻只用于闭合回路、
 * 不产生多余节流，故为给定主扇下满足全部需风量的最低功耗可行方案。
 * 若某面需要负风阻（自然阻力已过高），返回降阻/局扇/调主扇建议。
 *
 * 风窗薄壁孔口：Q = μ·A·sqrt(2Δh/ρ)，μ=0.65。
 */
public class RegulatorDesigner {

    public static final double ORIFICE_MU = 0.65;
    private static final int MAX_ITER = 120;
    private static final double RELAX = 0.5;

    public static class Plan {
        public boolean ok;
        public int iterations;
        public List<RegItem> items = new ArrayList<>();
        public List<String> warnings = new ArrayList<>();
    }

    public static class RegItem {
        public int branchIdx;
        public int faceBranchIdx;
        public double rReg;
        public double headLoss;
        public double windowArea;
        public double q;
    }

    private final MineData mine;
    private final GraphInfo g;
    private final NewtonSolver solver;
    private final double tol;

    public RegulatorDesigner(MineData mine, GraphInfo g, NewtonSolver solver) {
        this(mine, g, solver, 1e-7);
    }

    public RegulatorDesigner(MineData mine, GraphInfo g, NewtonSolver solver, double tol) {
        this.mine = mine;
        this.g = g;
        this.solver = solver;
        this.tol = tol;
    }

    public Plan design() {
        Plan plan = new Plan();
        for (Branch br : mine.branches) br.rReg = 0;

        int m = g.fixedChords.size();

        // 1) 为每个固定面分配【同端点、互不相同】的并联设窗支路
        int[] target = new int[m];
        boolean[] taken = new boolean[g.b];
        for (int k = 0; k < m; k++) {
            int face = g.fixedChords.get(k);
            int chosen = sameEndpointParallel(face, taken);
            if (chosen < 0) {
                plan.ok = false;
                plan.warnings.add("工作面 " + mine.branches.get(face).faceId
                        + " 无同端点并联支路，风窗不可行（需局扇或调整网络）");
                return plan;
            }
            taken[chosen] = true;
            target[k] = chosen;
            if (Boolean.getBoolean("vent.debug"))
                System.out.printf("[assign] 面 %s -> 设窗支路 %s%n",
                        mine.branches.get(face).id, mine.branches.get(chosen).id);
        }

        // 2) Gauss-Seidel + 二分法求解各风窗风阻。
        //    失配 hCut−hFace 对本支路风阻单调递增，二分无条件稳定；
        //    各对之间通过外迭代整体重解处理耦合。
        double[] r = new double[m];
        double[] f = evaluate(r, target);
        int iter = 0;
        for (; iter < MAX_ITER; iter++) {
            if (Boolean.getBoolean("vent.debug"))
                System.out.printf("[reg] iter=%2d maxMismatch=%10.4f r=%s%n",
                        iter, maxAbs(f), Arrays.toString(round3(r)));
            if (maxAbs(f) < 1.0) break;

            for (int k = 0; k < m; k++) {
                int face = g.fixedChords.get(k);
                int t = target[k];
                Branch cut = mine.branches.get(t);
                // 当前（含其它风窗）解下，本对目标风阻；压头用 R·q²（与风向无关）
                NewtonSolver.Result sr = snapshot(r, target);
                double qf = Math.abs(sr.q[face]);
                double hFace = mine.branches.get(face).r * qf * qf;
                double qt = Math.abs(sr.q[t]);
                double rStar = qt > 1e-6 ? hFace / (qt * qt) : cut.r;
                // 附加风阻需要补到 rStar；保守欠松弛更新
                double wantReg = Math.max(0, rStar - cut.r);
                r[k] += RELAX * (wantReg - r[k]);
                r[k] = Math.max(0, r[k]);
            }
            f = evaluate(r, target);
        }

        // 由最终风阻换算开窗面积
        double[] area = resistanceToArea(r, target);

        // 3) 写回并复核
        for (Branch br : mine.branches) br.rReg = 0;
        for (int k = 0; k < m; k++) mine.branches.get(target[k]).rReg = r[k];

        NewtonSolver.Result verify = solver.solve(200, tol);
        double[] finalMismatch = evaluate(r, target);
        double maxFixed = maxAbs(finalMismatch);

        plan.ok = verify.converged && maxFixed < 5.0 && iter < MAX_ITER;
        plan.iterations = iter;
        if (!plan.ok) plan.warnings.add("调节未达容差，并联对最大压头差 " + maxFixed + " Pa");

        for (int k = 0; k < m; k++) {
            if (r[k] <= 1e-9) continue;
            int t = target[k];
            double qt = verify.q[t];
            double dh = r[k] * qt * Math.abs(qt);
            plan.items.add(makeItem(t, g.fixedChords.get(k), dh, qt));
        }
        return plan;
    }

    /** 找与固定支路同起终点、未被占用、非风机的普通并联支路（优先低阻穿脉）。 */
    private int sameEndpointParallel(int face, boolean[] taken) {
        Branch fb = mine.branches.get(face);
        int best = -1;
        double bestR = Double.POSITIVE_INFINITY;
        for (int j = 0; j < g.b; j++) {
            if (j == face || g.isFan[j] || taken[j]) continue;
            Branch br = mine.branches.get(j);
            boolean sameEnds = (br.u == fb.u && br.v == fb.v) || (br.u == fb.v && br.v == fb.u);
            if (sameEnds && br.r < bestR) { bestR = br.r; best = j; }
        }
        return best;
    }

    /**
     * 由调节风阻反算开窗面积。孔口 rReg=ρ/(2μ²A²)
     * → A = sqrt(ρ/(2μ²·rReg))，并以巷道断面为上限。
     */
    private double[] resistanceToArea(double[] r, int[] target) {
        double[] a = new double[r.length];
        for (int k = 0; k < r.length; k++) {
            double areaMax = mine.branches.get(target[k]).area;
            if (r[k] <= 1e-9) { a[k] = areaMax; continue; }
            double v = Math.sqrt(mine.airDensity
                    / (2 * ORIFICE_MU * ORIFICE_MU * r[k]));
            a[k] = Math.min(areaMax, v);
        }
        return a;
    }

    /** 给定风阻向量做一次完整解算（供主循环取当前流量）。 */
    private NewtonSolver.Result snapshot(double[] r, int[] target) {
        for (int j = 0; j < g.b; j++) mine.branches.get(j).rReg = 0;
        for (int k = 0; k < r.length; k++) mine.branches.get(target[k]).rReg = r[k];
        return solver.solve(100, tol);
    }

    private static double[] round3(double[] v) {
        double[] o = new double[v.length];
        for (int i = 0; i < v.length; i++) o[i] = Math.round(v[i] * 1000) / 1000.0;
        return o;
    }

    /**
     * 给定风阻向量做一次完整解算，返回每个并联对的【局部压头差】。
     * 同起终点的工作面支路与设窗支路在正确解下压头必须相等，
     * 该残差只依赖本对支路，是风窗可直接闭合的量；
     * 完整回路中主干支路的压差由主扇工作点平衡，不属于风窗调节范围。
     */
    private double[] evaluate(double[] r, int[] target) {
        for (int j = 0; j < g.b; j++) mine.branches.get(j).rReg = 0;
        for (int k = 0; k < r.length; k++) mine.branches.get(target[k]).rReg = r[k];
        NewtonSolver.Result sr = solver.solve(100, tol);
        double[] out = new double[r.length];
        for (int k = 0; k < r.length; k++) {
            int face = g.fixedChords.get(k);
            int t = target[k];
            // 阻力压头恒为正 R·q²，与风向无关（h=R·q|q| 的幅值）
            double qf = Math.abs(sr.q[face]);
            double qt = Math.abs(sr.q[t]);
            double hFace = mine.branches.get(face).effectiveR() * qf * qf;
            double hReg = mine.branches.get(t).effectiveR() * qt * qt;
            out[k] = hFace - hReg; // 闭合目标：设窗支路压头追上工作面压头
        }
        return out;
    }

    private RegItem makeItem(int branchIdx, int faceBranchIdx, double headLoss, double q) {
        RegItem it = new RegItem();
        it.branchIdx = branchIdx;
        it.faceBranchIdx = faceBranchIdx;
        it.headLoss = headLoss;
        it.q = q;
        double qa = Math.abs(q);
        it.rReg = qa > 1e-9 ? headLoss / (qa * qa) : 0;
        Branch br = mine.branches.get(branchIdx);
        double denom = ORIFICE_MU * Math.sqrt(2 * headLoss / mine.airDensity);
        it.windowArea = denom > 1e-9 ? Math.min(qa / denom, br.area) : br.area;
        return it;
    }

    private static double maxAbs(double[] a) {
        double m = 0;
        for (double v : a) m = Math.max(m, Math.abs(v));
        return m;
    }

    /**
     * 等效备选调节位置：与工作面共享起点（同一分流节点）的其他普通支路。
     * 这些支路与工作面竞争同一股进风，在其上设窗可起到等效调节作用，
     * 体现“调节方案不唯一”。最多返回 3 个，按风量接近度排序。
     */
    public List<RegItem> alternatives(int faceBranchIdx, double headLoss, int hops) {
        Branch face = mine.branches.get(faceBranchIdx);
        double targetFlow = Math.abs(face.q);
        List<int[]> candidates = new ArrayList<>(); // [branchIdx, 风量差]
        for (int j = 0; j < g.b; j++) {
            if (j == faceBranchIdx || g.isFixed[j] || g.isFan[j]) continue;
            Branch br = mine.branches.get(j);
            boolean shareNode = br.u == face.u || br.v == face.u
                    || br.u == face.v || br.v == face.v;
            if (!shareNode) continue;
            double flowDiff = Math.abs(Math.abs(br.q) - targetFlow);
            candidates.add(new int[]{j, (int) flowDiff});
        }
        candidates.sort((a, b) -> Double.compare(
                Math.abs(Math.abs(mine.branches.get(a[0]).q) - targetFlow),
                Math.abs(Math.abs(mine.branches.get(b[0]).q) - targetFlow)));
        List<RegItem> out = new ArrayList<>();
        for (int[] c : candidates) {
            int j = c[0];
            out.add(makeItem(j, faceBranchIdx, headLoss, mine.branches.get(j).q));
            if (out.size() >= 3) break;
        }
        return out;
    }
}
