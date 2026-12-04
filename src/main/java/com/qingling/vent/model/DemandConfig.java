package com.qingling.vent.model;

/**
 * 需风量计算与风窗模型的可调参数（取自矿井设计规程/工程经验，可按矿规调整）。
 */
public final class DemandConfig {

    /** 每人每分钟新鲜风量下限，金属非金属矿山安全规程常用 4 m³/(min·人)。 */
    public final double personM3MinPerPerson;
    /** 炸药量排烟经验系数：Q(m³/min) = blastCoeff × A(kg) / t(min)，常用 25。 */
    public final double blastCoeff;
    /** 柴油设备单位功率配风，m³/(min·kW)，金属矿无轨设备设计常用 3.0~4.0。 */
    public final double dieselM3MinPerKw;
    /** 设计富裕系数（优化时所有工作面按 target = max(...) × safetyFactor 约束）。 */
    public final double safetyFactor;

    /** 风窗阻力模型 R_add = windowK / S_window²；windowK ≈ ρ/(2·Cd²)（默认 ρ=1.2, Cd≈0.86 → K≈0.81~1.0）。 */
    public final double windowK;
    /** 调节风窗最小开口面积 m²（过小则阻力过大、不便调节与安全）。 */
    public final double windowMinArea;
    /** 调节风窗最大开口面积 m²。 */
    public final double windowMaxArea;
    /** 空气密度 kg/m³。 */
    public final double airDensity;

    public DemandConfig(double personM3MinPerPerson, double blastCoeff,
                        double dieselM3MinPerKw, double safetyFactor,
                        double windowK, double windowMinArea, double windowMaxArea,
                        double airDensity) {
        this.personM3MinPerPerson = personM3MinPerPerson;
        this.blastCoeff = blastCoeff;
        this.dieselM3MinPerKw = dieselM3MinPerKw;
        this.safetyFactor = safetyFactor;
        this.windowK = windowK;
        this.windowMinArea = windowMinArea;
        this.windowMaxArea = windowMaxArea;
        this.airDensity = airDensity;
    }

    public static DemandConfig defaults() {
        return new DemandConfig(4.0, 25.0, 3.6, 1.0, 1.0, 0.25, 6.0, 1.2);
    }
}
