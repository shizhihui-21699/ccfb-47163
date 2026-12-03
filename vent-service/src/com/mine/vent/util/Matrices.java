package com.mine.vent.util;

/**
 * 稠密矩阵线性代数：高斯消元（列主元）解 A x = b。
 * 通风网络独立回路数通常 b-n+1，几百条巷道的中型矿也就几十阶，
 * 稠密求解足够快；代码保持简单可读，不引入外部数学库。
 */
public final class Matrices {

    private Matrices() {}

    /**
     * 求解线性方程组，返回 x；矩阵奇异时返回 null。
     * 调用方传入的 a、b 不会被修改。
     */
    public static double[] solve(double[][] a, double[] b) {
        int n = a.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            double best = Math.abs(m[col][col]);
            for (int r = col + 1; r < n; r++) {
                if (Math.abs(m[r][col]) > best) { best = Math.abs(m[r][col]); pivot = r; }
            }
            if (best < 1e-14) return null;
            if (pivot != col) {
                double[] t = m[pivot]; m[pivot] = m[col]; m[col] = t;
            }
            double piv = m[col][col];
            for (int r = 0; r < n; r++) {
                if (r == col) continue;
                double f = m[r][col] / piv;
                if (f == 0) continue;
                for (int c = col; c <= n; c++) m[r][c] -= f * m[col][c];
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = m[i][n] / m[i][i];
        return x;
    }

    /** 带岭回归正则的最小二乘 (AᵀA+λI)x = Aᵀb，用于节点压力恢复等超定问题。 */
    public static double[] regularizedLeastSquares(double[][] a, double[] b, double lambda) {
        int rows = a.length, cols = a[0].length;
        double[][] ata = new double[cols][cols];
        double[] atb = new double[cols];
        for (int i = 0; i < rows; i++) {
            for (int j = 0; j < cols; j++) {
                atb[j] += a[i][j] * b[i];
                for (int k = 0; k < cols; k++) ata[j][k] += a[i][j] * a[i][k];
            }
        }
        for (int j = 0; j < cols; j++) ata[j][j] += lambda;
        return solve(ata, atb);
    }
}
