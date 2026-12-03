package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FanCurve;
import com.mine.vent.model.MineData;

import java.util.ArrayList;
import java.util.List;

/**
 * 反风演习解算。
 *
 * 《金属非金属矿山安全规程》要求反风后主要风路风量不低于正常的 60%，
 * 且能在 10 min 内改变井下风流方向。实现方式（支路反向建模）：
 *  1) 每条支路交换起终点 u、v，使反风后的流动在新参考方向下仍为正流量，
 *     于是主扇反风特性曲线（对正流量定义）能够正常提供压头；
 *  2) 固定风量保持正值并按反风率折减（工作面仍需保证反向风量）；
 *  3) 主扇切换为反风特性曲线（压头折减），完整网络重新解算；
 *  4) 因支路方向已整体翻转，新解的正流量即对应物理上的反向风流，
 *     逐工作面核对反风率 |q_rev|/|q_normal| ≥ 目标值（默认 0.6）。
 */
public class ReversalService {

    private final MineData mine;
    private final double reverseRatio;

    public ReversalService(MineData mine, double reverseRatio) {
        this.mine = mine;
        this.reverseRatio = reverseRatio;
    }

    /** 生成一份可安全修改的反风数据副本（支路整体反向）。 */
    public MineData buildReversedData(MineData normal) {
        MineData rev = new MineData();
        rev.mineName = normal.mineName + "（反风演习）";
        rev.nodeCount = normal.nodeCount;
        rev.airDensity = normal.airDensity;
        for (Branch src : normal.branches) {
            Branch b = new Branch();
            b.id = src.id;
            // 交换起终点：反风后新参考方向与物理反向一致，流量保持正值可正常套曲线
            b.u = src.v;
            b.v = src.u;
            b.r = src.r;
            b.area = src.area;
            b.name = src.name;
            b.fanId = src.fanId;
            b.faceId = src.faceId;
            b.fixed = src.fixed;
            // 固定风量为正（方向已随支路翻转），按反风率折减
            b.fixedQ = src.fixed ? Math.abs(src.fixedQ) * reverseRatio : 0;
            // 反风演习保持正常工况的风窗配置不变（只校核反风率，不重新设计）
            b.rReg = src.rReg;
            rev.branches.add(b);
        }
        for (var e : normal.fans.entrySet()) {
            FanCurve f = e.getValue();
            if (f.reversed) {
                rev.fans.put(e.getKey(), f);
            } else {
                rev.fans.put(e.getKey(), reverseCurve(f));
            }
        }
        rev.faces.putAll(normal.faces);
        rev.reversedNetwork = true;
        return rev;
    }

    /**
     * 无显式反风曲线时按比例近似：同风量下压头折减为 ratio²（0.6²≈0.36），
     * 工程上反风装置（反风道/反转）效率折减大致在这个量级。
     */
    private FanCurve reverseCurve(FanCurve f) {
        double k = reverseRatio * reverseRatio;
        if (f.polynomial) {
            FanCurve r = FanCurve.poly(f.id, f.name + "·反风",
                    f.a0 * k, f.a1 * k, f.a2 * k);
            r.reversed = true;
            return r;
        }
        List<double[]> pts = new ArrayList<>();
        for (double[] p : f.points) pts.add(new double[]{p[0], p[1] * k});
        FanCurve r = FanCurve.table(f.id, f.name + "·反风", pts);
        r.reversed = true;
        return r;
    }

    public static class FaceReverseCheck {
        public String faceId;
        public double normalQ;
        public double reverseQ;
        public double ratio;
        public boolean pass;
    }

    public List<FaceReverseCheck> checkFaces(double[] normalQ, double[] reverseQ) {
        List<FaceReverseCheck> out = new ArrayList<>();
        for (int j = 0; j < mine.branches.size(); j++) {
            Branch br = mine.branches.get(j);
            if (br.faceId == null) continue;
            FaceReverseCheck c = new FaceReverseCheck();
            c.faceId = br.faceId;
            c.normalQ = Math.abs(normalQ[j]);
            c.reverseQ = Math.abs(reverseQ[j]);
            c.ratio = c.normalQ > 0 ? c.reverseQ / c.normalQ : 0;
            c.pass = c.ratio >= reverseRatio - 1e-9;
            out.add(c);
        }
        return out;
    }

    public double targetRatio() {
        return reverseRatio;
    }
}
