package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FanCurve;
import com.mine.vent.model.FaceRequirement;
import com.mine.vent.model.MineData;
import com.mine.vent.model.SolveResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 通风解算服务门面：需求计算 → 网络解算 → 风窗设计 → 整体复核 → 结果装配。
 * 同一份 MineData 可反复调用 solve；反风通过 ReversalService 生成副本后解算。
 */
public class VentService {

    public static final double TOL = 1e-7;
    public static final double FAN_EFFICIENCY = 0.75;
    public static final int ANNUAL_HOURS = 8000;

    private final double tol;

    public VentService() { this(TOL); }

    public VentService(double tol) { this.tol = tol; }

    public SolveResult solve(MineData mine) {
        return solve(mine, true);
    }

    public SolveResult solve(MineData mine, boolean designRegulators) {
        // 1) 按需供风：固定风量写回支路
        Map<String, AirDemandCalculator.Entry> demands = new AirDemandCalculator(mine).apply();

        // 2) 图骨架 + 网络解算
        GraphInfo g = GraphInfo.build(mine);
        NewtonSolver solver = new NewtonSolver(mine, g);

        RegulatorDesigner.Plan plan = null;
        if (designRegulators) {
            RegulatorDesigner designer = new RegulatorDesigner(mine, g, solver);
            plan = designer.design();
            if (!plan.ok) {
                SolveResult bad = new SolveResult();
                bad.converged = false;
                bad.warnings.addAll(plan.warnings);
                return bad;
            }
        }

        // 3) 最终整体复核解算
        NewtonSolver.Result sr = solver.solve(200, tol);
        SolveResult result = new SolveResult();
        result.converged = sr.converged;
        result.iterations = sr.iterations;
        result.finalResidual = sr.finalResidual;

        for (int j = 0; j < mine.branches.size(); j++) {
            Branch br = mine.branches.get(j);
            br.q = sr.q[j];
            br.h = sr.heads[j];
        }

        // 4) 支路状态
        for (Branch br : mine.branches) {
            SolveResult.BranchState st = new SolveResult.BranchState();
            st.branchId = br.id;
            st.name = br.name;
            st.q = round(br.q, 4);
            st.qAbs = round(Math.abs(br.q), 4);
            st.velocity = round(br.area > 0 ? br.q / br.area : 0, 3);
            st.h = round(br.h, 1);
            st.rReg = round(br.rReg, 6);
            st.fanId = br.fanId;
            st.faceId = br.faceId;
            if (br.rReg > 0) {
                st.regArea = round(windowArea(br, mine.airDensity), 3);
            }
            result.branchStates.add(st);
            double v = Math.abs(st.velocity);
            if (v > 4.0 + 1e-9) {
                result.warnings.add("支路 " + br.id + "（" + br.name + "）风速 "
                        + v + " m/s 超过 4 m/s 限值，需扩断面或降阻");
            }
        }

        // 5) 风机工作点：风量与压头取曲线值；onCurve 由含风机回路的 KVL 闭合度判定。
        //    解算中风机曲线直接进雅可比，收敛即意味着工作点落在曲线与网络阻力曲线的交点。
        for (Map.Entry<String, FanCurve> e : mine.fans.entrySet()) {
            Branch fb = findFanBranch(mine, e.getKey());
            FanCurve fan = e.getValue();
            SolveResult.FanState fs = new SolveResult.FanState();
            fs.fanId = fan.id;
            fs.name = fan.name;
            fs.q = round(Math.abs(fb.q), 3);
            double curveH = fan.head(Math.abs(fb.q));
            fs.h = round(curveH, 1);
            fs.efficiency = FAN_EFFICIENCY;
            fs.shaftPowerKw = round(fs.q * fs.h / (1000 * FAN_EFFICIENCY), 2);
            fs.annualEnergyMwh = round(fs.shaftPowerKw * ANNUAL_HOURS / 1000.0, 1);
            // 工作点判据：含该风机的基本回路 KVL 残差（收敛时应≈0）
            int fanIdx = mine.branches.indexOf(fb);
            int fanRow = g.chordIndex(fanIdx);
            double loopResidual = 0;
            if (fanRow >= 0) {
                for (int j = 0; j < mine.branches.size(); j++) {
                    double bv = g.cycleMatrix[fanRow][j];
                    if (bv != 0) loopResidual += bv * mine.branches.get(j).h;
                }
            }
            fs.onCurve = Math.abs(loopResidual) <= Math.max(5.0, 0.02 * curveH);
            if (!fs.onCurve) {
                result.warnings.add("风机 " + fan.id + " 工作点回路未闭合，偏差 "
                        + round(Math.abs(loopResidual), 1) + " Pa");
            }
            if (fb.q < 0) {
                result.warnings.add("风机 " + fan.id + " 出现倒流（q=" + round(fb.q, 2)
                        + "），风机压头不足以克服网路阻力");
            }
            result.fanStates.put(fan.id, fs);
        }
        result.totalFanPowerKw = result.fanStates.values().stream()
                .mapToDouble(f -> f.shaftPowerKw).sum();

        // 6) 工作面达标情况
        boolean reverseMode = mine.reversedNetwork;
        if (reverseMode) result.reversed = true;
        for (Branch br : mine.branches) {
            if (br.faceId == null) continue;
            FaceRequirement req = mine.faces.get(br.faceId);
            FaceRequirement.Demand d = req.compute(br.area);
            SolveResult.FaceState fc = new SolveResult.FaceState();
            fc.faceId = br.faceId;
            fc.name = req.name;
            fc.requiredQ = round(Math.abs(br.fixedQ), 3); // 反风时为折减后的目标风量
            fc.actualQ = round(Math.abs(br.q), 3);
            fc.governing = reverseMode ? "reversal" : d.governing;
            fc.satisfied = fc.actualQ + 1e-6 >= fc.requiredQ;
            result.faceStates.put(br.faceId, fc);
            if (!fc.satisfied && !reverseMode) {
                result.warnings.add("工作面 " + br.faceId + " 风量不足：需要 "
                        + fc.requiredQ + " m³/s，实际 " + fc.actualQ + " m³/s");
            }
        }

        // 7) 调节方案 + 备选位置
        if (plan != null) {
            RegulatorDesigner designer = new RegulatorDesigner(mine, g, solver);
            double totalLoss = 0;
            for (RegulatorDesigner.RegItem item : plan.items) {
                Branch rb = mine.branches.get(item.branchIdx);
                SolveResult.Regulator reg = new SolveResult.Regulator();
                reg.branchId = rb.id;
                reg.name = rb.name;
                reg.faceId = mine.branches.get(item.faceBranchIdx).faceId;
                reg.rReg = round(item.rReg, 6);
                reg.headLossPa = round(item.headLoss, 1);
                reg.windowArea = round(item.windowArea, 3);
                reg.roadwayArea = rb.area;
                reg.q = round(item.q, 3);
                result.regulators.add(reg);
                totalLoss += item.headLoss;

                List<SolveResult.Regulator> alts = new ArrayList<>();
                for (RegulatorDesigner.RegItem a : designer.alternatives(item.faceBranchIdx, item.headLoss, 3)) {
                    Branch ab = mine.branches.get(a.branchIdx);
                    SolveResult.Regulator ar = new SolveResult.Regulator();
                    ar.branchId = ab.id;
                    ar.name = ab.name;
                    ar.faceId = reg.faceId;
                    ar.rReg = round(a.rReg, 6);
                    ar.headLossPa = round(a.headLoss, 1);
                    ar.windowArea = round(a.windowArea, 3);
                    ar.roadwayArea = ab.area;
                    ar.q = round(a.q, 3);
                    alts.add(ar);
                }
                if (!alts.isEmpty()) result.alternatives.put(reg.faceId, alts);
            }
            result.totalRegulatorLossPa = round(totalLoss, 1);
        }
        return result;
    }

    private static double windowArea(Branch br, double rho) {
        double dh = br.rReg * br.q * Math.abs(br.q);
        if (dh <= 0) return br.area;
        double denom = RegulatorDesigner.ORIFICE_MU * Math.sqrt(2 * dh / rho);
        return denom <= 0 ? br.area : Math.min(Math.abs(br.q) / denom, br.area);
    }

    private static Branch findFanBranch(MineData mine, String fanId) {
        for (Branch b : mine.branches) if (fanId.equals(b.fanId)) return b;
        throw new IllegalStateException("风机 " + fanId + " 未安装在任何支路上");
    }

    private static double round(double v, int digits) {
        double p = Math.pow(10, digits);
        return Math.round(v * p) / p;
    }
}
