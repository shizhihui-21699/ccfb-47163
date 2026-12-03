package com.mine.vent.model;

/**
 * 采掘工作面需风量计算输入（《金属非金属矿山安全规程》/ 煤矿通风设计常用定额）。
 *
 * 三个独立准则分别计算后取最大值，再乘备用系数：
 *  - 人员：Q = 4 m³/(min·人) × 同时作业最多人数
 *  - 炸药：排烟风量 Q = 7.8 / t * sqrt(A*L²*N) 等简化式，工程上常用
 *          Q = 25 × sqrt(A*N)（m³/min），N 为一次爆破炸药量 kg，A 为断面 m²
 *  - 柴油设备：Q = 4 m³/(min·kW) × 设备总额定功率 kW
 */
public class FaceRequirement {
    public String faceId;
    public String name;
    public int workers;                 // 同时作业最多人数
    public double explosiveKg;          // 一次爆破最大炸药量 kg
    public double dieselKw;             // 柴油设备总额定功率 kW
    public double perWorkerM3Min = 4.0;
    public double explosiveCoef = 25.0; // Q = coef * sqrt(A * N)
    public double perDieselM3Min = 4.0;
    public double reserveFactor = 1.2;  // 备用/不均衡系数
    public double minVelocity = 0.25;   // 最低风速 m/s（金属矿硐室型常取 0.15，巷道型 0.25）
    public double maxVelocity = 4.0;    // 最高风速 m/s（采掘工作面一般 ≤4）

    public FaceRequirement() {}

    public FaceRequirement(String faceId, String name, int workers, double explosiveKg, double dieselKw) {
        this.faceId = faceId;
        this.name = name;
        this.workers = workers;
        this.explosiveKg = explosiveKg;
        this.dieselKw = dieselKw;
    }

    /** 计算结果，单位 m³/s。 */
    public static class Demand {
        public double byWorkers;
        public double byExplosive;
        public double byDiesel;
        public double byMinVelocity;
        public double required;          // 取最大并乘备用系数后
        public String governing;         // 控制因素
    }

    public Demand compute(double areaM2) {
        Demand d = new Demand();
        d.byWorkers = workers * perWorkerM3Min / 60.0;
        d.byExplosive = explosiveKg > 0
                ? explosiveCoef * Math.sqrt(areaM2 * explosiveKg) / 60.0
                : 0.0;
        d.byDiesel = dieselKw * perDieselM3Min / 60.0;
        d.byMinVelocity = minVelocity * areaM2;

        double m = Math.max(Math.max(d.byWorkers, d.byExplosive),
                Math.max(d.byDiesel, d.byMinVelocity));
        if (m == d.byWorkers) d.governing = "workers";
        else if (m == d.byExplosive) d.governing = "explosive";
        else if (m == d.byDiesel) d.governing = "diesel";
        else d.governing = "min-velocity";

        d.required = Math.ceil(m * reserveFactor * 100.0) / 100.0;
        return d;
    }
}
