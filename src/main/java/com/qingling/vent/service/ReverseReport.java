package com.qingling.vent.service;

import com.qingling.vent.model.SolveResult;

/**
 * 反风演习解算结果：正向基线、无窗反风、带推荐调风方案反风三种工况的对比，
 * 以及全网络风流方向反转统计。
 */
public final class ReverseReport {

    public final boolean converged;
    public final int iterations;
    public final double maxLoopResidual;

    /** 主扇正向工况。 */
    public final SolveResult forward;
    /** 主扇反转、风窗全部旁路（R=0）的反风工况。 */
    public final SolveResult reverseClean;
    /** 主扇反转、保留推荐调节风窗的反风工况。 */
    public final SolveResult reverseWithPlan;

    /** 参与方向统计的分支数（正向 |Q| 超过阈值）。 */
    public final int countedBranches;
    /** 反风后符号翻转的分支数。 */
    public final int flippedBranches;
    /** 方向翻转比例 0~1。 */
    public final double reversalFraction;
    /** 各分支 |Q_rev|/|Q_fwd| 的中位数。 */
    public final double medianMagnitudeRatio;

    public final double mainForwardQ;
    public final double mainForwardH;
    public final double mainForwardPowerKw;
    public final double mainReverseQ;
    public final double mainReverseH;
    public final double mainReversePowerKw;

    public ReverseReport(boolean converged, int iterations, double maxLoopResidual,
                         SolveResult forward, SolveResult reverseClean, SolveResult reverseWithPlan,
                         int countedBranches, int flippedBranches, double reversalFraction,
                         double medianMagnitudeRatio,
                         double mainForwardQ, double mainForwardH, double mainForwardPowerKw,
                         double mainReverseQ, double mainReverseH, double mainReversePowerKw) {
        this.converged = converged;
        this.iterations = iterations;
        this.maxLoopResidual = maxLoopResidual;
        this.forward = forward;
        this.reverseClean = reverseClean;
        this.reverseWithPlan = reverseWithPlan;
        this.countedBranches = countedBranches;
        this.flippedBranches = flippedBranches;
        this.reversalFraction = reversalFraction;
        this.medianMagnitudeRatio = medianMagnitudeRatio;
        this.mainForwardQ = mainForwardQ;
        this.mainForwardH = mainForwardH;
        this.mainForwardPowerKw = mainForwardPowerKw;
        this.mainReverseQ = mainReverseQ;
        this.mainReverseH = mainReverseH;
        this.mainReversePowerKw = mainReversePowerKw;
    }
}
