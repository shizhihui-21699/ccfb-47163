package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.MineData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 通风网络的图论骨架：
 *  - 并查集生成树（刻意把固定风量支路、风机支路留作余枝/弦）
 *  - 基本回路矩阵 B（弦 × 支路），符号约定见字段说明
 *  - 节点-支路关联矩阵 A，节点平衡 A·q = 0
 *
 * 符号约定：支路参考方向 u→v；
 *  A[node][j] = -1（node=u，流出）/ +1（node=v，流入）；
 *  弦 k 的基本回路方向与弦同向，B[k][j]=+1 表示支路 j 与回路同向。
 * 树支流量恒等关系：q_tree = Bᵀ·q_chord，自动满足节点平衡。
 */
public class GraphInfo {

    public final MineData mine;
    public final int n;                 // 节点数
    public final int b;                 // 支路数
    public final List<Integer> treeEdges = new ArrayList<>();
    public final List<Integer> chords = new ArrayList<>();
    public final List<Integer> fixedChords = new ArrayList<>();
    public final List<Integer> freeChords = new ArrayList<>();   // 牛顿迭代未知量（含风机弦）
    public final boolean[] isChord;
    public final boolean[] isFixed;
    public final boolean[] isFan;
    public double[][] cycleMatrix;      // #chords × b
    public double[][] incidence;        // n × b
    public int[] parent;                // 生成树父节点
    public int[] parentBranch;          // 连向父节点的树支编号
    public int[] depth;

    private GraphInfo(MineData mine) {
        this.mine = mine;
        this.n = mine.nodeCount;
        this.b = mine.branches.size();
        this.isChord = new boolean[b];
        this.isFixed = new boolean[b];
        this.isFan = new boolean[b];
    }

    public static GraphInfo build(MineData mine) {
        mine.validate();
        GraphInfo g = new GraphInfo(mine);
        List<Branch> brs = mine.branches;
        for (int j = 0; j < g.b; j++) {
            Branch br = brs.get(j);
            g.isFixed[j] = br.fixed;
            g.isFan[j] = br.fanId != null;
        }
        g.checkSpecialBranchesNotBridges();
        g.buildSpanningTree();
        g.buildCycleMatrix();
        g.buildIncidence();
        return g;
    }

    /** 固定支路/风机支路必须是非桥边（移除后图仍连通），否则无法作为弦参与回路解算。 */
    private void checkSpecialBranchesNotBridges() {
        for (int j = 0; j < b; j++) {
            if (!isFixed[j] && !isFan[j]) continue;
            if (isBridgeAfterRemoving(j)) {
                Branch br = mine.branches.get(j);
                String what = isFixed[j] ? "固定风量工作面支路 " : "风机支路 ";
                throw new IllegalStateException(what + br.id + "（" + br.name
                        + "）是桥边，没有并联风路。独头工作面应改用局扇压入式供风；"
                        + "主扇支路应让进风井与回风井都接到同一个地表大气节点。");
            }
        }
    }

    private boolean isBridgeAfterRemoving(int removed) {
        int[] uf = new int[n];
        for (int i = 0; i < n; i++) uf[i] = i;
        for (int j = 0; j < b; j++) {
            if (j == removed) continue;
            union(uf, mine.branches.get(j).u, mine.branches.get(j).v);
        }
        int root = find(uf, mine.branches.get(removed == 0 ? 1 : 0).u);
        for (int i = 1; i < n; i++) if (find(uf, i) != root) return true;
        return false;
    }

    /**
     * 生成树：先合并普通支路，再合并固定/风机支路——
     * 保证特殊支路只要不是桥边就一定落为弦。
     */
    private void buildSpanningTree() {
        int[] uf = new int[n];
        for (int i = 0; i < n; i++) uf[i] = i;
        // 第一轮：普通支路
        for (int j = 0; j < b; j++) {
            if (isFixed[j] || isFan[j]) continue;
            Branch br = mine.branches.get(j);
            if (union(uf, br.u, br.v)) treeEdges.add(j);
            else { chords.add(j); isChord[j] = true; }
        }
        // 第二轮：特殊支路（非桥边时必然成为弦）
        for (int j = 0; j < b; j++) {
            if (!isFixed[j] && !isFan[j]) continue;
            Branch br = mine.branches.get(j);
            if (union(uf, br.u, br.v)) {
                treeEdges.add(j); // 理论上不会发生（已做桥边校验）
            } else {
                chords.add(j);
                isChord[j] = true;
                if (isFixed[j]) fixedChords.add(j);
            }
        }
        for (int j : chords) if (!isFixed[j]) freeChords.add(j);

        // 由树边构造 parent/深度（邻接表 BFS）
        parent = new int[n];
        parentBranch = new int[n];
        depth = new int[n];
        Arrays.fill(parent, -1);
        Arrays.fill(parentBranch, -1);
        List<List<int[]>> adj = new ArrayList<>();
        for (int i = 0; i < n; i++) adj.add(new ArrayList<>());
        for (int j : treeEdges) {
            Branch br = mine.branches.get(j);
            adj.get(br.u).add(new int[]{br.v, j});
            adj.get(br.v).add(new int[]{br.u, j});
        }
        int[] queue = new int[n];
        int head = 0, tail = 0;
        queue[tail++] = 0;
        parent[0] = 0;
        while (head < tail) {
            int node = queue[head++];
            for (int[] e : adj.get(node)) {
                int to = e[0], edge = e[1];
                if (parent[to] != -1) continue;
                parent[to] = node;
                parentBranch[to] = edge;
                depth[to] = depth[node] + 1;
                queue[tail++] = to;
            }
        }
        if (tail != n) throw new IllegalStateException("通风网络不连通，节点 " + n + " 个但生成树只到达 " + tail);
    }

    /** 每条弦生成一个基本回路：弦 u→v + 树上 v→u 路径。 */
    private void buildCycleMatrix() {
        cycleMatrix = new double[chords.size()][b];
        for (int row = 0; row < chords.size(); row++) {
            int chord = chords.get(row);
            Branch c = mine.branches.get(chord);
            cycleMatrix[row][chord] = 1.0;
            // 从 v 沿父链上溯到 u（回路的闭合段）
            int a = c.v, bNode = c.u;
            int guard = 0;
            while (a != bNode && guard++ < n + 1) {
                if (depth[a] >= depth[bNode]) {
                    int edge = parentBranch[a];
                    Branch te = mine.branches.get(edge);
                    // 遍历方向是 a→parent[a]；支路参考方向 u→v
                    cycleMatrix[row][edge] = (te.u == a && te.v == parent[a]) ? 1.0 : -1.0;
                    a = parent[a];
                } else {
                    int edge = parentBranch[bNode];
                    Branch te = mine.branches.get(edge);
                    // 遍历方向是 parent[bNode]→bNode
                    cycleMatrix[row][edge] = (te.v == bNode && te.u == parent[bNode]) ? 1.0 : -1.0;
                    bNode = parent[bNode];
                }
            }
        }
    }

    private void buildIncidence() {
        incidence = new double[n][b];
        for (int j = 0; j < b; j++) {
            Branch br = mine.branches.get(j);
            incidence[br.u][j] = -1.0;
            incidence[br.v][j] = +1.0;
        }
    }

    /** 给定全部弦流量，按 q_tree = Bᵀ q_chord 还原满足节点平衡的完整流量场。 */
    public double[] flowsFromChords(double[] chordFlows) {
        double[] q = new double[b];
        for (int k = 0; k < chords.size(); k++) {
            q[chords.get(k)] = chordFlows[k];
            for (int j : treeEdges) q[j] += cycleMatrix[k][j] * chordFlows[k];
        }
        return q;
    }

    public int chordIndex(int branchIdx) {
        for (int k = 0; k < chords.size(); k++) if (chords.get(k) == branchIdx) return k;
        return -1;
    }

    private static int find(int[] uf, int x) {
        while (uf[x] != x) { uf[x] = uf[uf[x]]; x = uf[x]; }
        return x;
    }

    private static boolean union(int[] uf, int x, int y) {
        int rx = find(uf, x), ry = find(uf, y);
        if (rx == ry) return false;
        uf[rx] = ry;
        return true;
    }
}
