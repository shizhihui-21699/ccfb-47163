package com.qingling.vent.model;

/**
 * 单个工作面的需风量计算结果（单位统一为 m³/s）。
 */
public final class FaceDemand {

    public final String faceId;
    public final String faceName;
    public final String kind;
    /** 按人数：q = 4 m³/(min·人) × N，再 /60。 */
    public final double qPerson;
    /** 按炸药量（炮烟排出经验公式）：q_min = K_blast·A/t，再 /60。 */
    public final double qBlast;
    /** 按柴油设备功率：q_min = k_diesel·P，再 /60。 */
    public final double qDiesel;
    /** 三种算法的最大值（规程下限）。 */
    public final double required;
    /** 设计目标 = required × safetyFactor（优化约束使用）。 */
    public final double target;
    /** 起控制作用的因素：person / blast / diesel。 */
    public final String dominant;

    public FaceDemand(String faceId, String faceName, String kind,
                       double qPerson, double qBlast, double qDiesel,
                       double required, double target, String dominant) {
        this.faceId = faceId;
        this.faceName = faceName;
        this.kind = kind;
        this.qPerson = qPerson;
        this.qBlast = qBlast;
        this.qDiesel = qDiesel;
        this.required = required;
        this.target = target;
        this.dominant = dominant;
    }
}
