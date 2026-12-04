package com.qingling.vent.model;

/**
 * 通风网络节点（井口、中段车场、巷道交点、工作面端点、大气边界等）。
 */
public final class Node {

    public final String id;
    public final String name;
    /** surface / atmosphere / shaft_station / drift_junction / block / face / ramp / ... */
    public final String kind;
    /** 标高 m（虚构数据）。 */
    public final double elevation;
    /** 示意平面图坐标（仅用于可视化）。 */
    public final double x;
    public final double y;

    public Node(String id, String name, String kind, double elevation, double x, double y) {
        this.id = id;
        this.name = name;
        this.kind = kind;
        this.elevation = elevation;
        this.x = x;
        this.y = y;
    }
}
