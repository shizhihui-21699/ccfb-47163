package com.qingling.vent.model;

/**
 * 风机：安装在某条分支（{@link Edge#id}）上。分支方向取风机正常运转时的升压方向。
 *
 * <p>{@link #forward} 为正转特性；{@link #reverse} 为反转特性（以反风方向的
 * 流量幅值 Q≥0 为自变量的升压曲线）。反风曲线缺省时按正转曲线风压 ×0.85 近似
 * （轴流式主扇反转风量/风压能力通常略低，演习工况可接受）。</p>
 */
public final class Fan {

    public final String id;
    public final String name;
    public final String edgeId;
    public final FanCurve forward;
    public final FanCurve reverse;
    public final double motorPowerKw;

    public Fan(String id, String name, String edgeId, FanCurve forward, FanCurve reverse,
               double motorPowerKw) {
        this.id = id;
        this.name = name;
        this.edgeId = edgeId;
        this.forward = forward;
        this.reverse = reverse;
        this.motorPowerKw = motorPowerKw;
    }

    public FanCurve reverseCurve() {
        return reverse != null ? reverse : forward.scaledPressure(0.85);
    }

    /**
     * 沿分支安装方向的风机升压（Pa）。
     *
     * @param reverseMode 是否反风演习工况
     * @param qSigned     沿分支方向的有符号流量
     */
    public double headAlong(boolean reverseMode, double qSigned) {
        if (!reverseMode) {
            return forward.head(qSigned);
        }
        // 反转向：实际升压方向与分支方向相反。qSigned<0 时 -Hr(-q) 为沿分支方向的负升压。
        FanCurve rc = reverseCurve();
        return -rc.head(-qSigned);
    }

    /** {@link #headAlong} 对 qSigned 的导数，供牛顿迭代雅可比使用。 */
    public double derivativeAlong(boolean reverseMode, double qSigned) {
        if (!reverseMode) {
            return forward.derivative(qSigned);
        }
        return reverseCurve().derivative(-qSigned);
    }
}
