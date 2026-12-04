package com.qingling.vent.model;

/**
 * 采掘工作面及其三类需风计算输入。
 *
 * <ul>
 *   <li>{@code workers}：同时作业最多人数（人）；</li>
 *   <li>{@code blastKg}：一次爆破炸药消耗量（kg）；{@code blastVentMinutes}：要求排烟通风时间（min）；</li>
 *   <li>{@code dieselKw}：工作面柴油设备（铲运机、卡车、台车等）总功率（kW）。</li>
 * </ul>
 *
 * 工作面风量取三种算法结果的最大值（再乘设计富裕系数）。
 */
public final class WorkingFace {

    public final String id;
    public final String name;
    /** 风流测量分支 id：采场为贯穿巷道中的工作面分支；掘进为掘进巷道分支（与风筒局扇回路配套）。 */
    public final String edgeId;
    /** stope=采矿工作面，development=掘进工作面。 */
    public final String kind;
    public final int workers;
    public final double blastKg;
    public final double blastVentMinutes;
    public final double dieselKw;

    public WorkingFace(String id, String name, String edgeId, String kind,
                        int workers, double blastKg, double blastVentMinutes, double dieselKw) {
        this.id = id;
        this.name = name;
        this.edgeId = edgeId;
        this.kind = kind;
        this.workers = workers;
        this.blastKg = blastKg;
        this.blastVentMinutes = blastVentMinutes <= 0 ? 25.0 : blastVentMinutes;
        this.dieselKw = dieselKw;
    }
}
