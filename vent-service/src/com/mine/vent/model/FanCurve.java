package com.mine.vent.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 主扇特性曲线 H = f(Q)。
 *
 * 支持两种形式：
 *  1) 二次多项式 H = a0 + a1*Q + a2*Q²（a2 通常为负）
 *  2) 特性点表 (Q, H) 线性/分段插值
 *
 * 风机为有向设备：只在 q 沿安装方向（q>0）时提供压头；
 * 反风工况使用单独的反风曲线（reversed=true），通常只保证正常风量的 60%。
 */
public class FanCurve {
    public String id;
    public String name;
    public boolean polynomial;
    public double a0, a1, a2;                 // 多项式系数
    public List<double[]> points = new ArrayList<>(); // [Q m³/s, H Pa]
    public double ratedQ;
    public double ratedH;
    public boolean reversed = false;

    public FanCurve() {}

    public static FanCurve poly(String id, String name, double a0, double a1, double a2) {
        FanCurve f = new FanCurve();
        f.id = id;
        f.name = name;
        f.polynomial = true;
        f.a0 = a0;
        f.a1 = a1;
        f.a2 = a2;
        return f;
    }

    public static FanCurve table(String id, String name, List<double[]> pts) {
        FanCurve f = new FanCurve();
        f.id = id;
        f.name = name;
        f.polynomial = false;
        f.points = new ArrayList<>(pts);
        f.points.sort(Comparator.comparingDouble(p -> p[0]));
        f.ratedQ = f.points.get(f.points.size() - 1)[0];
        f.ratedH = headAt(f, f.ratedQ);
        return f;
    }

    /** 给定风量（带符号）下风机提供的压头，反向或停机时返回 0。 */
    public double head(double q) {
        if (q <= 0) return 0.0;
        if (polynomial) {
            double h = a0 + a1 * q + a2 * q * q;
            return Math.max(0.0, h);
        }
        return interp(q);
    }

    /** dH/dQ，数值/解析导数，供牛顿迭代构造雅可比。 */
    public double dHead(double q) {
        if (q <= 0) return 0.0;
        if (polynomial) {
            return a1 + 2 * a2 * q;
        }
        double eps = Math.max(1e-3, q * 1e-5);
        return (interp(q + eps) - interp(Math.max(0, q - eps))) / (2 * eps);
    }

    private double interp(double q) {
        List<double[]> p = points;
        if (q <= p.get(0)[0]) return p.get(0)[1];
        for (int i = 1; i < p.size(); i++) {
            if (q <= p.get(i)[0]) {
                double t = (q - p.get(i - 1)[0]) / (p.get(i)[0] - p.get(i - 1)[0]);
                return p.get(i - 1)[1] + t * (p.get(i)[1] - p.get(i - 1)[1]);
            }
        }
        return p.get(p.size() - 1)[1];
    }

    public static double headAt(FanCurve f, double q) {
        return f.head(q);
    }
}
