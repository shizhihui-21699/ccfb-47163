package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FanCurve;
import com.mine.vent.model.MineData;
import com.mine.vent.util.Matrices;

import java.util.ArrayList;
import java.util.List;

/**
 * 通风网络牛顿-拉夫逊解算（Hardy-Cross 迭代的矩阵形式）。
 *
 * 变量只取余枝中的自由弦流量 x；固定风量弦保持给定值；
 * 树支流量由 q_tree = Bᵀ·q_chord 代数还原，因此【节点风量平衡恒成立】，
 * 迭代只负责让每个独立回路的风压闭合（KVL）。
 *
 * 支路压头 h_j = (R_j+rReg_j)·q|q| − Hfan_j(q)
 * 回路残差 F_k = Σ_j B[k][j]·h_j
 * 雅可比   J_rc = Σ_j B[r][j]·(2(R+rReg)|q| − Hfan′(q))·B[c][j]
 * 每步解 J·Δx = −F，带阻尼限幅，直到全部回路残差低于容差。
 */
public class NewtonSolver {

    public static class Result {
        public boolean converged;
        public int iterations;
        public double finalResidual;
        public double[] q;
        public double[] heads;
        public double[] fixedRowResidual; // 固定弦对应回路的未闭合残差（供调节设计）
    }

    private final MineData mine;
    private final GraphInfo g;

    public NewtonSolver(MineData mine, GraphInfo g) {
        this.mine = mine;
        this.g = g;
    }

    public Result solve(int maxIter, double tol) {
        int nf = g.freeChords.size();
        int nc = g.chords.size();
        double[] x = initialFreeFlows();

        Result res = new Result();
        double residual = Double.POSITIVE_INFINITY;
        int iter = 0;
        for (; iter < maxIter; iter++) {
            double[] chordFlows = assembleChordFlows(x);
            double[] q = g.flowsFromChords(chordFlows);
            double[] heads = branchHeads(q);
            double[][] bMat = g.cycleMatrix;

            double[] fAll = new double[nc];
            for (int k = 0; k < nc; k++) {
                double f = 0;
                double[] row = bMat[k];
                for (int j = 0; j < g.b; j++) if (row[j] != 0) f += row[j] * heads[j];
                fAll[k] = f;
            }

            // 自由弦行构成雅可比
            double[][] jMat = new double[nf][nf];
            double[] rhs = new double[nf];
            for (int r = 0; r < nf; r++) {
                int kr = g.chordIndex(g.freeChords.get(r));
                double[] brow = bMat[kr];
                rhs[r] = -fAll[kr];
                for (int c = 0; c < nf; c++) {
                    int kc = g.chordIndex(g.freeChords.get(c));
                    double[] bcol = bMat[kc];
                    double val = 0;
                    for (int j = 0; j < g.b; j++) {
                        if (brow[j] == 0 || bcol[j] == 0) continue;
                        val += brow[j] * bcol[j] * derivative(j, q[j]);
                    }
                    jMat[r][c] = val;
                }
            }
            double ridge = 1e-10;
            double[] dx = Matrices.solve(jMat, rhs);
            if (dx == null) {
                for (int r = 0; r < nf; r++) jMat[r][r] += ridge;
                dx = Matrices.solve(jMat, rhs);
            }
            if (dx == null) {
                res.converged = false;
                res.iterations = iter;
                res.finalResidual = residual;
                res.q = g.flowsFromChords(assembleChordFlows(x));
                res.heads = branchHeads(res.q);
                res.fixedRowResidual = fAll;
                return res;
            }

            // 阻尼：单步流量变化不超过当前量级的一半，风机弦不允许越过零点
            double maxStep = 0;
            for (int r = 0; r < nf; r++) maxStep = Math.max(maxStep, Math.abs(dx[r]));
            double limit = Math.max(2.0, 0.5 * maxAbs(x));
            double damp = maxStep > limit ? limit / maxStep : 1.0;
            for (int r = 0; r < nf; r++) {
                int branchIdx = g.freeChords.get(r);
                x[r] += damp * dx[r];
                if (g.isFan[branchIdx]) x[r] = Math.max(x[r], 0.5);
            }

            double scale = headScale(heads);
            residual = 0;
            for (int k : freeRowIndices()) residual = Math.max(residual, Math.abs(fAll[k]));
            double relRes = residual / Math.max(scale, 1.0);
            double stepNorm = maxAbs(dx) * damp;
            if (relRes < tol && stepNorm < 1e-5) { iter++; break; }
        }

        double[] chordFlows = assembleChordFlows(x);
        double[] q = g.flowsFromChords(chordFlows);
        double[] heads = branchHeads(q);
        double[] fAll = new double[nc];
        for (int k = 0; k < nc; k++) {
            double f = 0;
            double[] row = g.cycleMatrix[k];
            for (int j = 0; j < g.b; j++) if (row[j] != 0) f += row[j] * heads[j];
            fAll[k] = f;
        }
        double[] freeFinal = new double[nf];
        for (int r = 0; r < nf; r++) {
            freeFinal[r] = fAll[g.chordIndex(g.freeChords.get(r))];
        }
        double finalRes = maxAbs(freeFinal);

        // 收敛只看自由回路：固定风量回路的残差由调节风窗闭合（见 RegulatorDesigner）
        res.converged = iter < maxIter
                && finalRes / Math.max(headScale(heads), 1.0) < tol * 10;
        res.iterations = iter;
        res.finalResidual = finalRes;
        res.q = q;
        res.heads = heads;
        res.fixedRowResidual = fAll;
        return res;
    }

    private int[] freeRowIndices() {
        int[] idx = new int[g.freeChords.size()];
        for (int r = 0; r < idx.length; r++) idx[r] = g.chordIndex(g.freeChords.get(r));
        return idx;
    }

    private double[] initialFreeFlows() {
        double[] x = new double[g.freeChords.size()];
        double demandSum = 0;
        for (int j : g.fixedChords) demandSum += Math.abs(mine.branches.get(j).fixedQ);
        for (int r = 0; r < x.length; r++) {
            int j = g.freeChords.get(r);
            x[r] = g.isFan[j] ? Math.max(demandSum * 1.25, 10.0) : 3.0;
        }
        return x;
    }

    private double[] assembleChordFlows(double[] x) {
        double[] chordFlows = new double[g.chords.size()];
        for (int k = 0; k < g.chords.size(); k++) {
            int j = g.chords.get(k);
            if (g.isFixed[j]) chordFlows[k] = mine.branches.get(j).fixedQ;
        }
        for (int r = 0; r < x.length; r++) {
            chordFlows[g.chordIndex(g.freeChords.get(r))] = x[r];
        }
        return chordFlows;
    }

    /** 支路压头（沿参考方向）：阻力项为正，风机提供压头为负。 */
    private double[] branchHeads(double[] q) {
        double[] h = new double[g.b];
        for (int j = 0; j < g.b; j++) {
            Branch br = mine.branches.get(j);
            h[j] = br.effectiveR() * q[j] * Math.abs(q[j]);
            if (br.fanId != null) h[j] -= mine.fans.get(br.fanId).head(q[j]);
        }
        return h;
    }

    /** dh/dq：阻力项导数 2(R+rReg)|q|，风机项减去 H′(q)。 */
    private double derivative(int j, double qj) {
        Branch br = mine.branches.get(j);
        double d = 2 * br.effectiveR() * Math.abs(qj);
        if (br.fanId != null) {
            FanCurve fan = mine.fans.get(br.fanId);
            d -= fan.dHead(qj);
        }
        return d;
    }

    private double headScale(double[] heads) {
        double s = 0;
        for (double h : heads) s = Math.max(s, Math.abs(h));
        return s;
    }

    private static double maxAbs(double[] a) {
        double m = 0;
        for (double v : a) m = Math.max(m, Math.abs(v));
        return m;
    }

    /** 校验节点平衡 A·q = 0（调试/测试用，正常构造下应恒为零）。 */
    public List<Double> nodeImbalance(double[] q) {
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < g.n; i++) {
            double s = 0;
            for (int j = 0; j < g.b; j++) s += g.incidence[i][j] * q[j];
            out.add(s);
        }
        return out;
    }
}
