package com.qingling.vent.model;

/**
 * 主扇/局扇特性曲线。
 *
 * <p>风压随流量的多项式曲线：{@code H(q) = c0 + c1*q + c2*q^2}，单位 Pa；
 * q 为沿风机安装方向（正常送风方向）的有符号流量，m³/s。效率曲线同形：
 * {@code eta(q) = e0 + e1*q + e2*q^2}（小数，0~1）。</p>
 *
 * <p>曲线允许在迭代过程中被以有符号 q 求值；物理有效区间为 [qMin, qMax]。</p>
 */
public final class FanCurve {

    public final double c0;
    public final double c1;
    public final double c2;
    public final double e0;
    public final double e1;
    public final double e2;
    public final double qMin;
    public final double qMax;

    public FanCurve(double c0, double c1, double c2,
                    double eta0, double eta1, double eta2,
                    double qMin, double qMax) {
        this.c0 = c0;
        this.c1 = c1;
        this.c2 = c2;
        this.e0 = eta0;
        this.e1 = eta1;
        this.e2 = eta2;
        this.qMin = qMin;
        this.qMax = qMax;
    }

    public static FanCurve constantEfficiency(double c0, double c1, double c2,
                                              double efficiency, double qMin, double qMax) {
        return new FanCurve(c0, c1, c2, efficiency, 0.0, 0.0, qMin, qMax);
    }

    public double head(double q) {
        return c0 + c1 * q + c2 * q * q;
    }

    public double derivative(double q) {
        return c1 + 2.0 * c2 * q;
    }

    public double efficiency(double q) {
        double e = e0 + e1 * q + e2 * q * q;
        if (e < 0.20) {
            return 0.20;
        }
        return e > 0.96 ? 0.96 : e;
    }

    /** 返回风压整体缩放 k 倍的曲线（用于反风曲线缺省时的近似）。 */
    public FanCurve scaledPressure(double k) {
        return new FanCurve(c0 * k, c1 * k, c2 * k, e0, e1, e2, qMin, qMax);
    }

    @Override
    public String toString() {
        return String.format("H(Q)=%.1f%+.3fQ%+.5fQ²", c0, c1, c2);
    }
}
