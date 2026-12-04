package com.qingling.vent.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一套完整的调风方案（调节方案不唯一：不同候选策略/起点会得到不同的风窗布置，
 * 均满足全部工作面需风约束，主扇功耗不同）。
 */
public final class RegulationScheme {

    /** 生成策略：LEVERAGE / DISTRICT / SURPLUS / SEEDED / REFINED ... */
    public String policy;
    /** 方案说明。 */
    public String description;
    /** 风窗设置（已按实际开口面积重算风阻并重新解算）。 */
    public final List<WindowPlacement> windows = new ArrayList<>();
    /** 施加本方案后的网络解算结果。 */
    public SolveResult solved;
    /** 全部工作面是否达标。 */
    public boolean feasible;
    /** 未达标工作面描述。 */
    public final List<String> unmet = new ArrayList<>();
    /** 主扇轴功率 kW（优化目标）。 */
    public double mainFanPowerKw;
    /** 全部风机（含局扇）轴功率 kW。 */
    public double totalFanPowerKw;
    /** 风窗总附加风阻（粗略的调节强度指标）。 */
    public double totalAddedResistance;
    /** 相对无调节基线的主扇功率变化 kW（负=更省）。 */
    public double powerDeltaKw;
    /** 算法迭代/解算次数等诊断信息。 */
    public final List<String> diagnostics = new ArrayList<>();

    /** 优化器内部工作图：edgeId -> 当前附加风阻（贪婪期望 R / 定稿实际 R）。 */
    public Map<String, Double> holdWinR = new LinkedHashMap<>();

    public int windowCount() {
        return windows.size();
    }
}
