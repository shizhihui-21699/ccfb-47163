package com.qingling.vent.solver;

import com.qingling.vent.model.Fan;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.SolveResult;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 通风网络解算器（回路法 / Hardy Cross 的牛顿形式）。
 *
 * <p>模型：分支风压规律 {@code h_e = R_e·q_e·|q_e| − H_fan(q_e)}，其中风机升压
 * 沿分支参考方向为正；节点连续方程 {@code A·q = 0}；独立回路风压闭合
 * {@code F_l = Σ_e S[l][e]·h_e = 0}。</p>
 *
 * <p>实现要点：</p>
 * <ol>
 *   <li>BFS 生成支撑树，每条弦对应一个基本回路，得到回路-分支符号矩阵 S；</li>
 *   <li>弦流量赋初值后由树叶消元求出全部树支流量，保证初值满足节点平衡；</li>
 *   <li>在回路修正量 λ 空间做阻尼牛顿：雅可比 {@code J = S·diag(h'_e)·Sᵀ}，
 *       回退线搜索；牛顿停滞时回退到经典 Hardy Cross 逐回路修正（阻尼 0.9）；</li>
 *   <li>支持反风工况（风机反转弯曲线、有符号流量自然反号）与附加风阻（调节风窗）；</li>
 *   <li>收敛后由树支关系恢复节点压力，并给出风机工作点；</li>
 *   <li>提供 {@link #sensitivityMatrix}（d q_target / d R_edge）供风窗优化使用，
 *       以及 {@link #scanSystemCurve}（固定主扇流量的节点压力牛顿）用于绘制
 *       “风机特性曲线 × 网络总阻力曲线”交点并与回路解互相校验。</li>
 * </ol>
 */
public final class NetworkSolver {

    private final MineNetwork net;
    private final int n;
    private final int m;
    private final int[] from;
    private final int[] to;
    /** adjacency[node] = {neighborNode, edgeIndex} */
    private final List<List<int[]>> adj;
    private final int refNode;

    private final int[] fanAtEdge; // edge index -> fan index, -1 if none

    private final boolean[] treeEdge;
    private final int[] treeParentNode;
    private final int[] treeParentEdge;

    private final List<int[]> loopEdges = new ArrayList<>();
    private final List<double[]> loopSigns = new ArrayList<>();
    /** signMatrix[l][e] = +1/-1/0：回路 l 遍历方向与分支 e 参考方向的关系。 */
    private final double[][] signMatrix;
    private final int loopCount;

    public NetworkSolver(MineNetwork net) {
        this.net = net;
        this.n = net.nodes.size();
        this.m = net.edges.size();
        this.from = new int[m];
        this.to = new int[m];
        this.adj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            adj.add(new ArrayList<>());
        }
        for (int e = 0; e < m; e++) {
            var edge = net.edges.get(e);
            int u = net.nodeIndex(edge.from);
            int v = net.nodeIndex(edge.to);
            if (u < 0 || v < 0) {
                throw new IllegalArgumentException("Edge " + edge.id + " endpoint missing");
            }
            from[e] = u;
            to[e] = v;
            adj.get(u).add(new int[]{v, e});
            adj.get(v).add(new int[]{u, e});
        }

        int ref = -1;
        for (int i = 0; i < n; i++) {
            String kind = net.nodes.get(i).kind;
            String id = net.nodes.get(i).id;
            if ("atmosphere".equals(kind) || "N_ATM".equals(id)) {
                ref = i;
                break;
            }
        }
        this.refNode = ref >= 0 ? ref : 0;

        this.fanAtEdge = new int[m];
        Arrays.fill(fanAtEdge, -1);
        for (int fi = 0; fi < net.fans.size(); fi++) {
            int ei = net.edgeIndex(net.fans.get(fi).edgeId);
            if (ei >= 0) {
                fanAtEdge[ei] = fi;
            }
        }

        // ---- spanning tree (BFS) ----
        this.treeEdge = new boolean[m];
        this.treeParentNode = new int[n];
        this.treeParentEdge = new int[n];
        Arrays.fill(treeParentNode, -1);
        Arrays.fill(treeParentEdge, -1);
        Deque<Integer> queue = new ArrayDeque<>();
        treeParentNode[refNode] = refNode;
        queue.add(refNode);
        int visited = 0;
        while (!queue.isEmpty()) {
            int u = queue.poll();
            visited++;
            for (int[] ae : adj.get(u)) {
                int v = ae[0];
                int e = ae[1];
                if (treeParentNode[v] == -1) {
                    treeParentNode[v] = u;
                    treeParentEdge[v] = e;
                    treeEdge[e] = true;
                    queue.add(v);
                }
            }
        }
        if (visited != n) {
            throw new IllegalStateException("通风网络不连通：仅 " + visited + "/" + n + " 个节点可达大气参考节点");
        }

        // ---- fundamental loops for each chord ----
        for (int c = 0; c < m; c++) {
            if (treeEdge[c]) {
                continue;
            }
            int u = from[c];
            int v = to[c];
            // 回路遍历：先沿弦参考方向 u→v（符号 +1），再沿支撑树 v→u 返回。
            List<int[]> path = treePath(v, u);
            int le = path.size() + 1;
            int[] es = new int[le];
            double[] ss = new double[le];
            es[0] = c;
            ss[0] = 1.0;
            for (int k = 0; k < path.size(); k++) {
                es[k + 1] = path.get(k)[0];
                ss[k + 1] = path.get(k)[1];
            }
            loopEdges.add(es);
            loopSigns.add(ss);
        }
        this.loopCount = loopEdges.size();
        this.signMatrix = new double[loopCount][m];
        for (int l = 0; l < loopCount; l++) {
            int[] es = loopEdges.get(l);
            double[] ss = loopSigns.get(l);
            for (int k = 0; k < es.length; k++) {
                signMatrix[l][es[k]] = ss[k];
            }
        }
    }

    /** 支撑树上 a→b 的路径，返回 {edgeIndex, sign}，sign 表示边参考方向是否与遍历一致。 */
    private List<int[]> treePath(int a, int b) {
        int[] parNode = new int[n];
        int[] parEdge = new int[n];
        Arrays.fill(parNode, -1);
        Deque<Integer> q = new ArrayDeque<>();
        parNode[a] = a;
        q.add(a);
        while (!q.isEmpty() && parNode[b] == -1) {
            int u = q.poll();
            for (int[] ae : adj.get(u)) {
                int v = ae[0];
                int e = ae[1];
                if (!treeEdge[e] || parNode[v] != -1) {
                    continue;
                }
                parNode[v] = u;
                parEdge[v] = e;
                q.add(v);
            }
        }
        if (parNode[b] == -1) {
            throw new IllegalStateException("支撑树上找不到路径 " + a + " -> " + b);
        }
        List<int[]> rev = new ArrayList<>();
        int cur = b;
        while (cur != a) {
            int e = parEdge[cur];
            int p = parNode[cur];
            double sign = (from[e] == p && to[e] == cur) ? 1.0 : -1.0;
            rev.add(new int[]{e, (int) sign});
            cur = p;
        }
        List<int[]> path = new ArrayList<>(rev.size());
        for (int i = rev.size() - 1; i >= 0; i--) {
            int[] x = rev.get(i);
            path.add(new int[]{x[0], x[1]});
        }
        return path;
    }

    public int nodeCount() {
        return n;
    }

    public int edgeCount() {
        return m;
    }

    public int loopCount() {
        return loopCount;
    }

    public int refNode() {
        return refNode;
    }

    public Options newOptions() {
        return new Options();
    }

    /** 解算选项。 */
    public static final class Options {
        public boolean reverseMode = false;
        /** edgeId -> 风窗附加风阻 Rw（N·s²/m⁸）。 */
        public Map<String, Double> addedResistance = new HashMap<>();
        /** 热启动：与边同序的上一次解算流量；null 则自动初始化。 */
        public double[] initialFlows;
        public double residualTolPa = 1e-7;
        public int maxIterations = 80;
        public boolean hardyFallback = true;
    }

    // ------------------------------------------------------------------
    // 核心解算
    // ------------------------------------------------------------------

    public SolveResult solve(Options opt) {
        long t0 = System.nanoTime();
        SolveResult res = new SolveResult();
        res.reverseMode = opt.reverseMode;
        res.loopCount = loopCount;

        double[] rEff = new double[m];
        for (int e = 0; e < m; e++) {
            Double add = opt.addedResistance.get(net.edges.get(e).id);
            rEff[e] = net.edges.get(e).r + (add == null ? 0.0 : add);
            if (rEff[e] < 0) {
                rEff[e] = 0.0;
            }
        }

        double[] q = initializeFlows(opt);
        double[] f = residuals(q, rEff, opt.reverseMode);
        double maxF = maxAbs(f);
        int iterations = 0;
        boolean converged = maxF < opt.residualTolPa;
        String method = "newton-loop";
        String warning = null;

        for (int iter = 1; iter <= opt.maxIterations && !converged; iter++) {
            iterations = iter;
            double[][] j = jacobian(q, rEff, opt.reverseMode);
            double[] rhs = new double[loopCount];
            for (int l = 0; l < loopCount; l++) {
                rhs[l] = -f[l];
            }
            double[] dLam = DenseLU.solve(j, rhs);

            double norm0 = norm2(f);
            double alpha = 1.0;
            double[] qAccepted = null;
            double[] fAccepted = null;
            for (int bt = 0; bt < 14; bt++) {
                double[] qn = q.clone();
                for (int l = 0; l < loopCount; l++) {
                    double dl = alpha * dLam[l];
                    int[] es = loopEdges.get(l);
                    double[] ss = loopSigns.get(l);
                    for (int k = 0; k < es.length; k++) {
                        qn[es[k]] += ss[k] * dl;
                    }
                }
                double[] fn = residuals(qn, rEff, opt.reverseMode);
                double nn = norm2(fn);
                if (nn < norm0 * (1.0 - 1e-4 * alpha) || nn < 1e-20) {
                    qAccepted = qn;
                    fAccepted = fn;
                    break;
                }
                alpha *= 0.5;
            }
            if (qAccepted == null) {
                warning = "牛顿回退线搜索失败（iter=" + iter + ", maxF=" + maxF + "），转 Hardy Cross";
                break;
            }
            q = qAccepted;
            f = fAccepted;
            maxF = maxAbs(f);
            if (maxF < opt.residualTolPa) {
                converged = true;
            }
        }

        if (!converged && opt.hardyFallback) {
            method = "hardy-cross";
            int sweeps = runHardyCross(q, f, rEff, opt.reverseMode);
            iterations += sweeps;
            f = residuals(q, rEff, opt.reverseMode);
            maxF = maxAbs(f);
            if (maxF < 1e-4) {
                converged = true;
                warning = warning == null ? null : warning + "；Hardy Cross 收敛";
            } else {
                warning = (warning == null ? "" : warning + "；") + "Hardy Cross 后残差仍为 " + maxF;
            }
        }

        res.converged = converged;
        res.iterations = iterations;
        res.method = method;
        res.warning = warning;
        res.flows = q;
        res.loopResiduals = f;
        res.maxLoopResidual = maxF;
        res.maxNodeBalance = nodeBalanceMax(q);
        res.pressures = recoverPressures(q, rEff, opt.reverseMode);
        res.elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        buildFanPoints(res, q, opt.reverseMode);
        return res;
    }

    /** 由弦流量初值 + 树叶消元构造满足节点平衡的初始流量。 */
    private double[] initializeFlows(Options opt) {
        if (opt.initialFlows != null && opt.initialFlows.length == m) {
            return opt.initialFlows.clone();
        }
        double[] q = new double[m];
        boolean[] assigned = new boolean[m];
        // 弦赋统一小初值（方向取边参考方向；多数边的参考方向按预期风流方向构造）
        for (int e = 0; e < m; e++) {
            if (!treeEdge[e]) {
                q[e] = 1.5;
                assigned[e] = true;
            }
        }
        int[] deg = new int[n];
        for (int e = 0; e < m; e++) {
            if (treeEdge[e]) {
                deg[from[e]]++;
                deg[to[e]]++;
            }
        }
        Deque<Integer> leaves = new ArrayDeque<>();
        for (int v = 0; v < n; v++) {
            if (deg[v] == 1) {
                leaves.add(v);
            }
        }
        while (!leaves.isEmpty()) {
            int v = leaves.poll();
            if (deg[v] != 1) {
                continue;
            }
            int te = -1;
            for (int[] ae : adj.get(v)) {
                int e = ae[1];
                if (treeEdge[e] && !assigned[e]) {
                    te = e;
                    break;
                }
            }
            if (te < 0) {
                deg[v] = 0;
                continue;
            }
            double known = 0.0;
            for (int[] ae : adj.get(v)) {
                int e = ae[1];
                if (e == te) {
                    continue;
                }
                known += incidence(v, e) * q[e];
            }
            double aTe = incidence(v, te); // ±1
            q[te] = -known / aTe;
            assigned[te] = true;
            int nb = from[te] == v ? to[te] : from[te];
            deg[v] = 0;
            deg[nb]--;
            if (deg[nb] == 1) {
                leaves.add(nb);
            }
        }
        // 极端情况下未消元的树支置零
        for (int e = 0; e < m; e++) {
            if (treeEdge[e] && !assigned[e]) {
                q[e] = 0.0;
            }
        }
        return q;
    }

    private double incidence(int node, int e) {
        return (from[e] == node) ? 1.0 : -1.0;
    }

    /** 经典 Hardy Cross 逐回路修正（Gauss-Seidel，立即更新）。返回扫掠次数。 */
    private int runHardyCross(double[] q, double[] fIgnored, double[] rEff, boolean reverse) {
        for (int sweep = 1; sweep <= 5000; sweep++) {
            double maxDelta = 0.0;
            for (int l = 0; l < loopCount; l++) {
                int[] es = loopEdges.get(l);
                double[] ss = loopSigns.get(l);
                double fl = 0.0;
                double dl = 0.0;
                for (int k = 0; k < es.length; k++) {
                    int e = es[k];
                    double h = headDrop(e, q[e], rEff, reverse);
                    fl += ss[k] * h;
                    dl += headDerivative(e, q[e], rEff, reverse);
                }
                if (Math.abs(dl) < 1e-12) {
                    dl = dl < 0 ? -1e-12 : 1e-12;
                }
                double delta = -fl / dl * 0.9;
                for (int k = 0; k < es.length; k++) {
                    int e = es[k];
                    q[e] += ss[k] * delta;
                }
                maxDelta = Math.max(maxDelta, Math.abs(delta));
            }
            if (maxDelta < 1e-9 && sweep > 5) {
                return sweep;
            }
        }
        return 5000;
    }

    // ------------------------------------------------------------------
    // 方程与雅可比
    // ------------------------------------------------------------------

    /** 分支沿参考方向的压降 h = R q|q| − Hfan(q)。 */
    private double headDrop(int e, double q, double[] rEff, boolean reverse) {
        double h = rEff[e] * q * Math.abs(q);
        int fi = fanAtEdge[e];
        if (fi >= 0) {
            h -= net.fans.get(fi).headAlong(reverse, q);
        }
        return h;
    }

    /** dh/dq = 2R|q| − H'fan(q)。 */
    private double headDerivative(int e, double q, double[] rEff, boolean reverse) {
        double d = 2.0 * rEff[e] * Math.abs(q);
        int fi = fanAtEdge[e];
        if (fi >= 0) {
            d -= net.fans.get(fi).derivativeAlong(reverse, q);
        }
        return d;
    }

    private double[] residuals(double[] q, double[] rEff, boolean reverse) {
        double[] f = new double[loopCount];
        for (int l = 0; l < loopCount; l++) {
            int[] es = loopEdges.get(l);
            double[] ss = loopSigns.get(l);
            double sum = 0.0;
            for (int k = 0; k < es.length; k++) {
                sum += ss[k] * headDrop(es[k], q[es[k]], rEff, reverse);
            }
            f[l] = sum;
        }
        return f;
    }

    /** J[l][k] = Σ_e S[l][e]·h'_e·S[k][e]。 */
    private double[][] jacobian(double[] q, double[] rEff, boolean reverse) {
        double[][] j = new double[loopCount][loopCount];
        for (int e = 0; e < m; e++) {
            double d = headDerivative(e, q[e], rEff, reverse);
            if (d == 0.0) {
                d = 1e-12;
            }
            for (int l = 0; l < loopCount; l++) {
                double sl = signMatrix[l][e];
                if (sl == 0.0) {
                    continue;
                }
                for (int k = 0; k < loopCount; k++) {
                    double sk = signMatrix[k][e];
                    if (sk != 0.0) {
                        j[l][k] += sl * sk * d;
                    }
                }
            }
        }
        for (int l = 0; l < loopCount; l++) {
            if (Math.abs(j[l][l]) < 1e-12) {
                j[l][l] += 1e-10;
            }
        }
        return j;
    }

    private double nodeBalanceMax(double[] q) {
        double[] bal = new double[n];
        for (int e = 0; e < m; e++) {
            bal[from[e]] += q[e];
            bal[to[e]] -= q[e];
        }
        double mx = 0;
        for (double b : bal) {
            mx = Math.max(mx, Math.abs(b));
        }
        return mx;
    }

    /** 沿支撑树由 p_from − p_to = h_e 恢复节点压力（参考节点为 0），按树遍历顺序传递。 */
    private double[] recoverPressures(double[] q, double[] rEff, boolean reverse) {
        double[] p = new double[n];
        Arrays.fill(p, Double.NaN);
        p[refNode] = 0.0;
        Deque<Integer> walk = new ArrayDeque<>();
        walk.add(refNode);
        while (!walk.isEmpty()) {
            int u = walk.poll();
            for (int[] ae : adj.get(u)) {
                int v = ae[0];
                int e = ae[1];
                if (!treeEdge[e] || !Double.isNaN(p[v])) {
                    continue;
                }
                double h = headDrop(e, q[e], rEff, reverse);
                if (from[e] == u && to[e] == v) {
                    p[v] = p[u] - h;
                } else {
                    // 边参考方向为 v→u：p_v − p_u = h
                    p[v] = p[u] + h;
                }
                walk.add(v);
            }
        }
        return p;
    }

    private void buildFanPoints(SolveResult res, double[] q, boolean reverse) {
        for (Fan fan : net.fans) {
            int e = net.edgeIndex(fan.edgeId);
            if (e < 0) {
                continue;
            }
            double qs = q[e];
            double qMag = Math.abs(qs);
            double head;
            double eta;
            if (!reverse) {
                head = fan.forward.head(qs);
                eta = fan.forward.efficiency(qMag);
            } else {
                head = fan.reverseCurve().head(qMag);
                eta = fan.reverseCurve().efficiency(qMag);
            }
            res.fanPoints.add(new SolveResult.FanPoint(
                    fan.id, fan.name, fan.edgeId, qs, qMag, head, eta, reverse));
        }
    }

    // ------------------------------------------------------------------
    // 灵敏度：d q_target / d R_edge（供风窗优化）
    // ------------------------------------------------------------------

    /**
     * 计算在已收敛工作点附近，目标分支流量对各分支总风阻的灵敏度矩阵。
     *
     * @param res         收敛解（其 reverseMode 决定风机曲线）
     * @param targetEdges 关心的流量分支索引（如各工作面测量分支）
     * @param added       本次解算使用的风窗附加风阻
     * @return 矩阵 [targetIdx][edgeIdx] = ∂q_target/∂R_edge（q 为沿参考方向有符号流量）
     */
    public double[][] sensitivityMatrix(SolveResult res, int[] targetEdges,
                                        Map<String, Double> added) {
        double[] rEff = effectiveResistances(added);
        double[][] j = jacobian(res.flows, rEff, res.reverseMode);
        double[][] out = new double[targetEdges.length][m];
        for (int e = 0; e < m; e++) {
            double[] rhs = new double[loopCount];
            double explicit = res.flows[e] * Math.abs(res.flows[e]); // ∂h_e/∂R_e
            for (int l = 0; l < loopCount; l++) {
                rhs[l] = -signMatrix[l][e] * explicit;
            }
            double[] dLam = DenseLU.solve(j, rhs);
            for (int ti = 0; ti < targetEdges.length; ti++) {
                int t = targetEdges[ti];
                double dq = 0.0;
                for (int l = 0; l < loopCount; l++) {
                    dq += signMatrix[l][t] * dLam[l];
                }
                out[ti][e] = dq;
            }
        }
        return out;
    }

    public double[] effectiveResistances(Map<String, Double> added) {
        double[] rEff = new double[m];
        for (int e = 0; e < m; e++) {
            Double add = added == null ? null : added.get(net.edges.get(e).id);
            rEff[e] = net.edges.get(e).r + (add == null ? 0.0 : add);
            if (rEff[e] < 0) {
                rEff[e] = 0.0;
            }
        }
        return rEff;
    }

    // ------------------------------------------------------------------
    // 网络总阻力曲线扫描（固定各风机流量，节点压力牛顿）
    // ------------------------------------------------------------------

    /**
     * 扫描主扇流量 Q 下网络所需风机升压 H_sys(Q)。除主扇外的风机（局扇）流量
     * 固定为基线解值（局扇-风筒-掘进巷回路在拓扑上自成闭环，与主网络压力解耦）。
     *
     * @return 每行 {Q(m³/s), H_req(Pa)}，按 Q 升序
     */
    public double[][] scanSystemCurve(SolveResult base, Map<String, Double> added, double[] qValues) {
        Fan main = net.mainFan();
        int mainEdge = net.edgeIndex(main.edgeId);
        double[] rEff = effectiveResistances(added);

        // 各风机边的固定流量
        double[] fixedFanQ = new double[m];
        boolean[] isFixedFan = new boolean[m];
        for (Fan f : net.fans) {
            int e = net.edgeIndex(f.edgeId);
            isFixedFan[e] = true;
            fixedFanQ[e] = base.flows[e];
        }

        double[] pInit = base.pressures.clone();
        List<double[]> points = new ArrayList<>();
        for (double qMain : qValues) {
            fixedFanQ[mainEdge] = qMain; // 正向扫描，主扇沿安装方向
            double[] p = solvePressuresFixedFans(rEff, isFixedFan, fixedFanQ, pInit);
            if (p == null) {
                continue;
            }
            pInit = p;
            double dp = p[from[mainEdge]] - p[to[mainEdge]];
            double hReq = rEff[mainEdge] * qMain * qMain - dp;
            points.add(new double[]{qMain, hReq});
        }
        points.sort((a, b) -> Double.compare(a[0], b[0]));
        return points.toArray(new double[0][]);
    }

    /**
     * 固定所有风机边流量时的节点压力牛顿解。被动分支 q = sign(Δp)√(|Δp|/R)。
     * 返回压力数组（参考节点为 0）；不收敛返回 null。
     */
    private double[] solvePressuresFixedFans(double[] rEff, boolean[] isFixedFan,
                                             double[] fixedFanQ, double[] pInit) {
        double[] p = pInit == null ? new double[n] : pInit.clone();
        p[refNode] = 0.0;
        int[] unknown = new int[n - 1];
        int[] pos = new int[n];
        Arrays.fill(pos, -1);
        int idx = 0;
        for (int v = 0; v < n; v++) {
            if (v != refNode) {
                unknown[idx] = v;
                pos[v] = idx++;
            }
        }
        int nu = unknown.length;

        for (int iter = 0; iter < 60; iter++) {
            double[] q = new double[m];
            for (int e = 0; e < m; e++) {
                q[e] = edgeFlowFromPressure(e, p, rEff, isFixedFan[e], fixedFanQ[e]);
            }
            double[] g = new double[nu];
            double maxG = 0;
            for (int ui = 0; ui < nu; ui++) {
                int node = unknown[ui];
                double b = 0;
                for (int[] ae : adj.get(node)) {
                    int e = ae[1];
                    b += incidence(node, e) * q[e];
                }
                g[ui] = b;
                maxG = Math.max(maxG, Math.abs(b));
            }
            if (maxG < 1e-8) {
                return p;
            }
            double[][] j = new double[nu][nu];
            for (int e = 0; e < m; e++) {
                if (isFixedFan[e]) {
                    continue;
                }
                double dp = p[from[e]] - p[to[e]];
                double qq = Math.abs(dp) == 0 ? 0 : Math.sqrt(Math.abs(dp) / Math.max(rEff[e], 1e-9));
                double gDeriv = 1.0 / (2.0 * Math.max(rEff[e], 1e-9) * Math.max(qq, 1e-3));
                int rf = pos[from[e]];
                int rt = pos[to[e]];
                if (rf >= 0) {
                    j[rf][rf] += gDeriv;
                    if (rt >= 0) {
                        j[rf][rt] -= gDeriv;
                    }
                }
                if (rt >= 0) {
                    j[rt][rt] += gDeriv;
                    if (rf >= 0) {
                        j[rt][rf] -= gDeriv;
                    }
                }
            }
            double[] rhs = new double[nu];
            for (int i = 0; i < nu; i++) {
                rhs[i] = -g[i];
            }
            double[] dp = DenseLU.solve(j, rhs);
            // 简单阻尼 + 接受判据
            double norm0 = norm2(g);
            double alpha = 1.0;
            boolean accepted = false;
            for (int bt = 0; bt < 10; bt++) {
                double[] pn = p.clone();
                for (int ui = 0; ui < nu; ui++) {
                    pn[unknown[ui]] = p[unknown[ui]] + alpha * dp[ui];
                }
                pn[refNode] = 0;
                double[] qn = new double[m];
                for (int e = 0; e < m; e++) {
                    qn[e] = edgeFlowFromPressure(e, pn, rEff, isFixedFan[e], fixedFanQ[e]);
                }
                double norm1 = 0;
                for (int ui = 0; ui < nu; ui++) {
                    int node = unknown[ui];
                    double b = 0;
                    for (int[] ae : adj.get(node)) {
                        b += incidence(node, ae[1]) * qn[ae[1]];
                    }
                    norm1 += b * b;
                }
                if (Math.sqrt(norm1) < Math.sqrt(norm0) * (1 - 1e-4 * alpha)) {
                    p = pn;
                    accepted = true;
                    break;
                }
                alpha *= 0.5;
            }
            if (!accepted) {
                return null;
            }
        }
        // 最后再校验一次
        double maxG = 0;
        for (int ui = 0; ui < nu; ui++) {
            int node = unknown[ui];
            double b = 0;
            for (int[] ae : adj.get(node)) {
                int e = ae[1];
                double qq = edgeFlowFromPressure(e, p, rEff, isFixedFan[e], fixedFanQ[e]);
                b += incidence(node, e) * qq;
            }
            maxG = Math.max(maxG, Math.abs(b));
        }
        return maxG < 1e-5 ? p : null;
    }

    /** 压力法分支流量：风机边取固定流量；被动分支按二次阻力律由压差求流。 */
    private double edgeFlowFromPressure(int e, double[] p, double[] rEff,
                                        boolean fixedFan, double fixedQ) {
        if (fixedFan) {
            return fixedQ;
        }
        double dp = p[from[e]] - p[to[e]];
        if (dp == 0.0) {
            return 0.0;
        }
        return Math.signum(dp) * Math.sqrt(Math.abs(dp) / Math.max(rEff[e], 1e-9));
    }

    /** 在扫描曲线上求 H_sys(Q) 与风机曲线 H_fan(Q) 的交点（分段线性插值 + 二分）。 */
    public double[] intersectFanCurve(double[][] systemCurve, Fan fan) {
        FanCurveAccessor fc = q -> fan.forward.head(q);
        if (systemCurve.length < 2) {
            return null;
        }
        java.util.function.DoubleUnaryOperator hsys = q -> {
            if (q <= systemCurve[0][0]) {
                return systemCurve[0][1];
            }
            for (int i = 1; i < systemCurve.length; i++) {
                if (q <= systemCurve[i][0]) {
                    double q0 = systemCurve[i - 1][0];
                    double h0 = systemCurve[i - 1][1];
                    double q1 = systemCurve[i][0];
                    double h1 = systemCurve[i][1];
                    double t = (q - q0) / (q1 - q0);
                    return h0 + t * (h1 - h0);
                }
            }
            return systemCurve[systemCurve.length - 1][1];
        };
        double lo = systemCurve[0][0];
        double hi = systemCurve[systemCurve.length - 1][0];
        double dLo = hsys.applyAsDouble(lo) - fc.head(lo);
        double dHi = hsys.applyAsDouble(hi) - fc.head(hi);
        if (dLo * dHi > 0) {
            // 扫描区间内无交点，返回残差最小的端点
            if (Math.abs(dLo) < Math.abs(dHi)) {
                return new double[]{lo, hsys.applyAsDouble(lo)};
            }
            return new double[]{hi, hsys.applyAsDouble(hi)};
        }
        for (int it = 0; it < 80; it++) {
            double mid = 0.5 * (lo + hi);
            double dMid = hsys.applyAsDouble(mid) - fc.head(mid);
            if (Math.abs(dMid) < 1e-6) {
                return new double[]{mid, fc.head(mid)};
            }
            if (dLo * dMid <= 0) {
                hi = mid;
                dHi = dMid;
            } else {
                lo = mid;
                dLo = dMid;
            }
        }
        double q = 0.5 * (lo + hi);
        return new double[]{q, fc.head(q)};
    }

    private interface FanCurveAccessor {
        double head(double q);
    }

    private static double maxAbs(double[] a) {
        double m = 0;
        for (double v : a) {
            m = Math.max(m, Math.abs(v));
        }
        return m;
    }

    private static double norm2(double[] a) {
        double s = 0;
        for (double v : a) {
            s += v * v;
        }
        return s;
    }
}
