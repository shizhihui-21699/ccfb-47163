package com.qingling.vent.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次网络解算的完整结果。
 */
public final class SolveResult {

    public boolean converged;
    public int iterations;
    /** newton-loop / hardy-cross-fallback / pressure-fixed ... */
    public String method;
    public long elapsedMs;

    /** 与 {@link MineNetwork#edges} 同序的有符号风量 m³/s（沿 Edge.from→to）。 */
    public double[] flows;
    /** 与 {@link MineNetwork#nodes} 同序的节点相对压力 Pa（参考大气节点为 0）。 */
    public double[] pressures;

    /** 独立回路数。 */
    public int loopCount;
    /** 各回路风压闭合残差 Pa（Σ ±(RQ|Q| − Hfan)）。 */
    public double[] loopResiduals;
    /** 最大节点风量平衡残差 m³/s（Σ A·Q）。 */
    public double maxNodeBalance;
    /** 最大回路闭合残差 Pa。 */
    public double maxLoopResidual;

    public boolean reverseMode;
    public String warning;

    public final List<FanPoint> fanPoints = new ArrayList<>();

    public double flowOf(String edgeId, MineNetwork net) {
        int i = net.edgeIndex(edgeId);
        return i < 0 || flows == null ? Double.NaN : flows[i];
    }

    /** 某工作面测量分支的实际风量幅值 m³/s。 */
    public double faceFlow(WorkingFace face, MineNetwork net) {
        double q = flowOf(face.edgeId, net);
        return Math.abs(q);
    }

    /** 主扇轴功率 kW（按各风机效率曲线）。 */
    public double totalShaftPowerKw() {
        double sum = 0;
        for (FanPoint fp : fanPoints) {
            sum += fp.shaftPowerKw;
        }
        return sum;
    }

    /** 主扇（非局扇）轴功率 kW —— 调节优化的目标量。 */
    public double mainFanShaftPowerKw(MineNetwork net) {
        Fan main = net.mainFan();
        if (main == null) {
            return totalShaftPowerKw();
        }
        for (FanPoint fp : fanPoints) {
            if (fp.fanId.equals(main.id)) {
                return fp.shaftPowerKw;
            }
        }
        return 0;
    }

    /** 单个风机工作点。 */
    public static final class FanPoint {
        public final String fanId;
        public final String fanName;
        public final String edgeId;
        /** 沿分支安装方向的有符号流量。 */
        public final double qSigned;
        /** 实际送风方向流量幅值 m³/s。 */
        public final double q;
        /** 风机在实际方向提供的升压 Pa。 */
        public final double headPa;
        public final double efficiency;
        /** 空气功率 H·Q kW。 */
        public final double airPowerKw;
        /** 轴功率 H·Q/η kW。 */
        public final double shaftPowerKw;
        public final boolean reverse;

        public FanPoint(String fanId, String fanName, String edgeId, double qSigned,
                        double q, double headPa, double efficiency, boolean reverse) {
            this.fanId = fanId;
            this.fanName = fanName;
            this.edgeId = edgeId;
            this.qSigned = qSigned;
            this.q = q;
            this.headPa = headPa;
            this.efficiency = efficiency;
            this.airPowerKw = headPa * q / 1000.0;
            this.shaftPowerKw = this.airPowerKw / Math.max(0.2, efficiency);
            this.reverse = reverse;
        }
    }
}
