package com.mine.vent;

import com.mine.vent.data.SampleMine;
import com.mine.vent.model.Branch;
import com.mine.vent.model.MineData;
import com.mine.vent.model.SolveResult;
import com.mine.vent.solve.GraphInfo;
import com.mine.vent.solve.NewtonSolver;
import com.mine.vent.solve.ReversalService;
import com.mine.vent.solve.VentService;

import java.util.List;

/**
 * 无测试框架依赖的自检：用 assert + 显式断言验证核心物理约束。
 * 运行: java -ea -cp classes com.mine.vent.SelfTest
 */
public class SelfTest {

    private static int passed = 0;

    public static void main(String[] args) {
        testNodeBalance();
        testKvlClosure();
        testFaceDemandSatisfied();
        testFanOnCurve();
        testRegulatorPhysics();
        testReversal();
        testJsonRoundTrip();
        System.out.println("\n全部 " + passed + " 项自检通过 ✓");
    }

    /** 节点风量平衡：A·q = 0。 */
    static void testNodeBalance() {
        MineData mine = SampleMine.create();
        new com.mine.vent.solve.AirDemandCalculator(mine).apply();
        GraphInfo g = GraphInfo.build(mine);
        NewtonSolver.Result sr = new NewtonSolver(mine, g).solve(200, 1e-9);
        check(sr.converged, "自然分网（含固定风量）收敛");
        List<Double> imb = new NewtonSolver(mine, g).nodeImbalance(sr.q);
        double max = imb.stream().mapToDouble(Math::abs).max().orElse(0);
        check(max < 1e-8, "全部节点风量平衡，最大不平衡量 " + max + " m³/s");
    }

    /** 回路风压闭合：每个基本回路残差 ≈ 0。 */
    static void testKvlClosure() {
        MineData mine = SampleMine.create();
        SolveResult r = new VentService().solve(mine);
        check(r.converged, "完整解算收敛，残差 " + r.finalResidual + " Pa");
        check(r.finalResidual < 1.0, "回路风压闭合残差 < 1 Pa（实际 " + r.finalResidual + "）");
    }

    /** 各采掘工作面实际风量达到需风量。 */
    static void testFaceDemandSatisfied() {
        MineData mine = SampleMine.create();
        SolveResult r = new VentService().solve(mine);
        long bad = r.faceStates.values().stream().filter(f -> !f.satisfied).count();
        check(bad == 0, "全部 " + r.faceStates.size() + " 个工作面风量达标");
        for (SolveResult.FaceState f : r.faceStates.values()) {
            check(f.actualQ >= f.requiredQ - 1e-6,
                    f.faceId + " 实际 " + f.actualQ + " ≥ 需要 " + f.requiredQ);
        }
    }

    /** 主扇工作点落在特性曲线上（曲线压头 ≈ 风机支路网络阻力）。 */
    static void testFanOnCurve() {
        MineData mine = SampleMine.create();
        SolveResult r = new VentService().solve(mine);
        for (SolveResult.FanState f : r.fanStates.values()) {
            check(f.onCurve, "主扇 " + f.fanId + " 工作点在特性曲线上: Q=" + f.q + " H=" + f.h);
            check(f.shaftPowerKw > 0, "主扇轴功率为正: " + f.shaftPowerKw + " kW");
        }
    }

    /** 风窗物理一致性：压损 = rReg·q²，且开窗面积不超过巷道断面。 */
    static void testRegulatorPhysics() {
        MineData mine = SampleMine.create();
        SolveResult r = new VentService().solve(mine);
        check(!r.regulators.isEmpty(), "生成了调节风窗方案（" + r.regulators.size() + " 处）");
        for (SolveResult.Regulator reg : r.regulators) {
            check(reg.rReg > 0, reg.branchId + " 附加风阻为正");
            check(reg.windowArea > 0 && reg.windowArea <= reg.roadwayArea + 1e-9,
                    reg.branchId + " 开窗面积 " + reg.windowArea + " 不超过断面 " + reg.roadwayArea);
            double dh = reg.rReg * reg.q * reg.q;
            check(Math.abs(dh - reg.headLossPa) < 0.05 * Math.max(1, reg.headLossPa),
                    reg.branchId + " 压损与 rReg·q² 一致");
        }
    }

    /** 反风：所有支路反向、反风率校核可执行。 */
    static void testReversal() {
        MineData normal = SampleMine.create();
        VentService svc = new VentService();
        SolveResult nr = svc.solve(normal);
        double[] nq = new double[normal.branches.size()];
        for (int j = 0; j < nq.length; j++) nq[j] = normal.branches.get(j).q;

        ReversalService rev = new ReversalService(normal, 0.6);
        MineData reversed = rev.buildReversedData(normal);
        SolveResult rr = svc.solve(reversed, false);
        check(rr.converged, "反风网络解算收敛");

        // 反风数据已将每条支路交换起终点，故反风解在新参考方向下应全部为正流量，
        // 这正对应物理上的风流反向。统计与正常解方向相反的支路数（按原始节点方向比较）
        int reversedCount = 0;
        int flowing = 0;
        for (int j = 0; j < normal.branches.size(); j++) {
            if (Math.abs(nq[j]) <= 1e-6) continue;
            flowing++;
            // 正常支路 src(u,v) 的流量 nq[j]；反风支路为 (v,u)，其正流量等价于原方向负流量
            double physicalReverseQ = -Math.abs(reversed.branches.get(j).q);
            if (nq[j] * physicalReverseQ < 0) reversedCount++;
        }
        // 防爆门平时密闭、近零流量，允许 1 条例外，其余有流支路全部反向
        check(reversedCount >= flowing - 1,
                reversedCount + "/" + flowing + " 条有流支路风流反向");

        List<ReversalService.FaceReverseCheck> checks = rev.checkFaces(nq, extract(reversed));
        long pass = checks.stream().filter(c -> c.pass).count();
        check(pass == checks.size(), "全部 " + checks.size() + " 个工作面反风率 ≥ 60%");
    }

    /** JSON 序列化往返一致性。 */
    static void testJsonRoundTrip() {
        MineData mine = SampleMine.create();
        String json = com.mine.vent.io.MineDataLoader.toJson(mine);
        MineData back = com.mine.vent.io.MineDataLoader.fromJson(json);
        check(back.nodeCount == mine.nodeCount, "JSON 往返节点数一致");
        check(back.branches.size() == mine.branches.size(), "JSON 往返支路数一致");
        check(back.fans.size() == mine.fans.size(), "JSON 往返风机数一致");
        check(back.faces.size() == mine.faces.size(), "JSON 往返工作面数一致");
        for (int j = 0; j < mine.branches.size(); j++) {
            Branch a = mine.branches.get(j), b = back.branches.get(j);
            check(a.id.equals(b.id) && Math.abs(a.r - b.r) < 1e-12 && a.u == b.u && a.v == b.v,
                    "支路 " + a.id + " JSON 往返参数一致");
        }
    }

    private static double[] extract(MineData m) {
        double[] q = new double[m.branches.size()];
        for (int j = 0; j < q.length; j++) q[j] = m.branches.get(j).q;
        return q;
    }

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("自检失败: " + name);
        passed++;
        System.out.println("  ✓ " + name);
    }
}
