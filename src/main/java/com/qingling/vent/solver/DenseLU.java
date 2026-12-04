package com.qingling.vent.solver;

/**
 * 稠密线性方程组高斯消元（部分主元）。网络独立回路数通常只有几十到上百，
 * 稠密 LU 比稀疏实现更简单可靠；灵敏度分析中对每个候选边复用同一矩阵多次求解。
 */
public final class DenseLU {

    private DenseLU() {
    }

    /** 求解 A·x = b，A 为 n×n，返回 x。矩阵会被复制，不修改入参。 */
    public static double[] solve(double[][] a, double[] b) {
        int n = a.length;
        if (n == 0) {
            return new double[0];
        }
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }

        for (int col = 0; col < n; col++) {
            int pivot = col;
            double best = Math.abs(m[col][col]);
            for (int r = col + 1; r < n; r++) {
                double v = Math.abs(m[r][col]);
                if (v > best) {
                    best = v;
                    pivot = r;
                }
            }
            if (pivot != col) {
                double[] tmp = m[col];
                m[col] = m[pivot];
                m[pivot] = tmp;
            }
            double pv = m[col][col];
            if (Math.abs(pv) < 1e-14) {
                // 正则化，避免零主元（理论上 D=SDS^T 正定，此处仅为数值保险）
                m[col][col] += 1e-10;
                pv = m[col][col];
            }
            for (int r = col + 1; r < n; r++) {
                double f = m[r][col] / pv;
                if (f == 0.0) {
                    continue;
                }
                m[r][col] = 0.0;
                for (int c = col + 1; c <= n; c++) {
                    m[r][c] -= f * m[col][c];
                }
            }
        }

        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            double s = m[i][n];
            for (int j = i + 1; j < n; j++) {
                s -= m[i][j] * x[j];
            }
            x[i] = s / m[i][i];
        }
        return x;
    }
}
