package com.qingling.vent.model;

/**
 * 巷道/分支（网络边）。
 *
 * <p>风阻 {@link #r} 为大吉（Atkinson）风阻 R，单位 N·s²/m⁸（= kg/m⁷），
 * 满足风压损失 {@code h = R·Q·|Q|}（Q 为沿 {@link #from}→{@link #to} 方向的
 * 有符号风量 m³/s）。数据文件中可直接给 R；生成器也可用摩擦公式
 * {@code R = α·L·U/S³} 由摩擦阻力系数 α、长度 L、周长 U、断面积 S 推算。</p>
 */
public final class Edge {

    public final String id;
    public final String name;
    public final String from;
    public final String to;
    /** intake_shaft / return_shaft / level_haulage / level_return / crosscut /
     *  stope_face / cut_roadway / return_raise / development / duct / ramp /
     *  station_drift / connector / surface_link / fan ... */
    public final String type;
    public final double r;
    public final double lengthM;
    public final double areaM2;
    /** 是否允许设置调节风窗（井筒、风机分支、风筒等为 false）。 */
    public final boolean regulable;
    /** 若该分支代表某采掘工作面的风流测量分支，关联的工作面 id。 */
    public final String faceId;
    /** 可视化坐标（可选）。 */
    public final double x1, y1, x2, y2;

    public Edge(String id, String name, String from, String to, String type,
                double r, double lengthM, double areaM2, boolean regulable,
                String faceId, double x1, double y1, double x2, double y2) {
        this.id = id;
        this.name = name;
        this.from = from;
        this.to = to;
        this.type = type;
        this.r = r;
        this.lengthM = lengthM;
        this.areaM2 = areaM2;
        this.regulable = regulable;
        this.faceId = faceId;
        this.x1 = x1;
        this.y1 = y1;
        this.x2 = y2;
        this.y2 = y2;
    }

    public boolean isFanEdge() {
        return "fan".equals(type);
    }
}
