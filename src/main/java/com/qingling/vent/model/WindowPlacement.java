package com.qingling.vent.model;

/**
 * 一个调节风窗的最终设置：所在巷道、开口面积与对应的附加风阻。
 */
public final class WindowPlacement {

    public final String edgeId;
    public final String edgeName;
    public final String edgeType;
    /** 风窗开口面积 m²（由附加风阻按 R_add = K/S² 反算并限幅）。 */
    public final double openingAreaM2;
    /** 风窗附加风阻 N·s²/m⁸。 */
    public final double addedResistance;
    /** 该巷道原风阻。 */
    public final double baseResistance;

    public WindowPlacement(String edgeId, String edgeName, String edgeType,
                          double openingAreaM2, double addedResistance, double baseResistance) {
        this.edgeId = edgeId;
        this.edgeName = edgeName;
        this.edgeType = edgeType;
        this.openingAreaM2 = openingAreaM2;
        this.addedResistance = addedResistance;
        this.baseResistance = baseResistance;
    }
}
