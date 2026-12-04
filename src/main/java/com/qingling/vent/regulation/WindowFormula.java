package com.qingling.vent.regulation;

import com.qingling.vent.model.DemandConfig;

/**
 * 调节风窗的开口面积 ↔ 附加风阻换算。
 *
 * <p>采用矿山通风工程常用的风窗阻力模型（薄壁孔口/调节窗局部阻力）：</p>
 * <pre>
 *   R_w = K_w / S_w²          （N·s²/m⁸）
 *   S_w = sqrt(K_w / R_w)     （m²）
 * </pre>
 * <p>其中 K_w ≈ ρ/(2·C_d²)：空气密度 ρ≈1.2 kg/m³、流量系数 C_d≈0.75~0.86 时
 * K_w≈0.81~1.07，数据文件取 {@code window.k=1.0}。该式与中文矿井通风文献中
 * “调节风窗风阻 R_c = 0.81/S_c²”的经验形式一致。</p>
 *
 * <p>风窗是在巷道内增设的局部阻力，与巷道原有风阻串联：R_eff = R_road + R_w。</p>
 */
public final class WindowFormula {

    public final double k;
    public final double minArea;
    public final double maxArea;

    public WindowFormula(DemandConfig cfg) {
        this.k = cfg.windowK;
        this.minArea = cfg.windowMinArea;
        this.maxArea = cfg.windowMaxArea;
    }

    /** 给定开口面积求附加风阻。 */
    public double resistanceOfArea(double areaM2) {
        double s = Math.max(areaM2, 1e-6);
        return k / (s * s);
    }

    /** 给定附加风阻求理论开口面积（未限幅）。 */
    public double areaOfResistance(double addedR) {
        return Math.sqrt(k / Math.max(addedR, 1e-12));
    }

    /** 单扇风窗允许的最大附加风阻（对应最小开口面积）。 */
    public double maxResistance() {
        return resistanceOfArea(minArea);
    }

    /**
     * 把优化得到的“期望附加风阻”映射为可施工的开口面积并按物理边界限幅，
     * 返回 {@code [开口面积, 实际附加风阻]}（限幅后实际 R 可能与期望值不同，
     * 调用方应再用实际 R 重新解算确认）。
     */
    public double[] mapToPhysicalWindow(double wantedR, double roadwayArea) {
        double wantedArea = areaOfResistance(wantedR);
        double areaCeiling = Math.min(maxArea, Math.max(minArea, roadwayArea * 0.95));
        double area = wantedArea;
        if (area < minArea) {
            area = minArea;
        }
        if (area > areaCeiling) {
            area = areaCeiling;
        }
        return new double[]{area, resistanceOfArea(area)};
    }
}
