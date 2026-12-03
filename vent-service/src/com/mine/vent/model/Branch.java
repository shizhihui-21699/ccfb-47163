package com.mine.vent.model;

/**
 * 一条巷道（网络支路）。
 *
 * 支路方向 u -> v 仅为拓扑参考方向；解算结果 q 的正负表示实际风向，
 * 阻力定律 h = R * q * |q| 对正反向流动均成立。
 */
public class Branch {
    public String id;
    public int u;                 // 起点节点编号
    public int v;                 // 终点节点编号
    public double r;              // 风阻 N·s²/m⁸（h = R·q|q|）
    public double area = 8.0;     // 断面积 m²，用于风速与风窗面积计算
    public String name;
    public String fanId;          // 非空表示该支路安装风机（主扇/局扇）
    public String faceId;         // 非空表示该支路为采掘工作面（按需固定风量支路）
    public boolean fixed;         // 是否为固定风量支路（解算后由服务统一标记）
    public double fixedQ;         // 固定风量 m³/s（带符号，正为参考方向）
    public double rReg;           // 调节风窗附加风阻 N·s²/m⁸（解算结果）
    public double q;              // 解算风量 m³/s（带符号）
    public double h;              // 支路总压降 Pa（含调节、风机）

    public Branch() {}

    public Branch(String id, int u, int v, double r, double area, String name) {
        this.id = id;
        this.u = u;
        this.v = v;
        this.r = r;
        this.area = area;
        this.name = name;
    }

    /** 不含风机、含调节风窗的支路阻力。 */
    public double effectiveR() {
        return r + rReg;
    }

    /** 自然阻力（含风窗）造成的压力降，沿参考方向计。 */
    public double resistHead() {
        return effectiveR() * q * Math.abs(q);
    }
}
