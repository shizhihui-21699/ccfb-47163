package com.mine.vent.data;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FaceRequirement;
import com.mine.vent.model.FanCurve;
import com.mine.vent.model.MineData;

import java.util.List;

/**
 * 虚构中型地下金属矿「宏岭铁矿」通风网络（标准抽出式通风）。
 *
 * 拓扑原则（保证每个工作面都有同向、同端点的真并联支路，调节自由度独立）：
 *   地表节点 0 —— 进风井到各水平进风节点 J_in；
 *   每个水平：进风节点 → 若干组并联支路（高阻工作面 FACE 与低阻穿脉 CUT 同起终点）
 *             → 水平回风节点 J_ex —— 回风井回到地表；
 *   主扇装在回风井出口（抽出式），防爆门平时密闭仅作拓扑并联。
 *
 * 规模：20 个节点、37 条巷道，7 个采掘工作面（5 采场 + 1 柴油硐室 + 1 独头掘进），
 * 独立回路 b-n+1 = 18。主扇特性 H=3200−0.012Q²（Pa）。
 *
 * 风阻量级参考《矿井通风系统设计手册》：
 *  井筒/主巷 0.02–0.4，穿脉 0.3–0.9，采场/掘进面 2–8（N·s²/m⁸）。
 */
public final class SampleMine {

    private SampleMine() {}

    public static MineData create() {
        MineData m = new MineData();
        m.mineName = "宏岭铁矿（虚构中型地下金属矿）";
        m.airDensity = 1.18;
        m.nodeCount = 20;
        List<Branch> br = m.branches;

        // ---------- 节点编号 ----------
        // 0 地表
        // -200m: 进风 1，并联汇点 2/3，回风 4
        // -350m: 进风 5，并联汇点 6/7/8，回风 9
        // -500m: 进风 10，并联汇点 11/12，回风 13
        // 回风井节点 14(-500) 15(-350) 16(-200)；进风井下车场 17,18,19
        final int SURFACE = 0;

        // ---------- 进风井（地表 → 各水平进风节点） ----------
        br.add(new Branch("S-IN-1", 0, 17, 0.080, 28.0, "进风井 0~-200m（φ6m 砼碹）"));
        br.add(new Branch("S-IN-2", 17, 18, 0.095, 28.0, "进风井 -200~-350m"));
        br.add(new Branch("S-IN-3", 18, 19, 0.110, 28.0, "进风井 -350~-500m"));
        br.add(plain("L1-IN-MAIN", 17, 1, 0.22, 14.0, "-200m 进风主干"));
        br.add(plain("L2-IN-MAIN", 18, 5, 0.30, 13.0, "-350m 进风主干"));
        br.add(plain("L3-IN-MAIN", 19, 10, 0.38, 12.0, "-500m 进风主干"));

        // ---------- 回风井 ----------
        Branch fan = new Branch("S-EX-FAN", 16, 0, 0.050, 28.0, "回风井出口主扇段（抽出式）");
        fan.fanId = "F-MAIN";
        br.add(fan);
        br.add(new Branch("S-DOOR", 16, 0, 500.0, 12.0, "地表防爆门（平时密闭，拓扑并联）"));
        br.add(plain("S-EX-2", 15, 16, 0.075, 28.0, "回风井 -350~-200m"));
        br.add(plain("S-EX-3", 14, 15, 0.090, 28.0, "回风井 -500~-350m"));
        br.add(plain("L1-EX-MAIN", 4, 16, 0.20, 14.0, "-200m 回风主干"));
        br.add(plain("L2-EX-MAIN", 9, 15, 0.28, 13.0, "-350m 回风主干"));
        br.add(plain("L3-EX-MAIN", 13, 14, 0.36, 12.0, "-500m 回风主干"));

        // ---------- -200m 中段：两组并联（工作面 FACE 与穿脉 CUT 同起终点） ----------
        // 进风 1 → 汇点 2（第一组）/ 汇点 3（第二组）→ 回风 4
        br.add(plain("L1-IN-A", 1, 2, 0.30, 11.0, "-200m 1#进风联巷"));
        br.add(plain("L1-IN-B", 1, 3, 0.34, 11.0, "-200m 2#进风联巷"));
        br.add(face("L1-ST1", 2, 4, 3.20, 14.0, "-200m 1#采场工作面", "FACE-1"));
        br.add(plain("L1-CUT1", 2, 4, 0.80, 9.0, "-200m 1#穿脉旁路（可设风窗）"));
        br.add(face("L1-ST2", 3, 4, 4.10, 11.5, "-200m 2#采场工作面", "FACE-2"));
        br.add(plain("L1-CUT2", 3, 4, 1.00, 9.0, "-200m 2#穿脉旁路（可设风窗）"));

        // ---------- -350m 中段：三组并联（2 采场 + 1 柴油硐室） ----------
        br.add(plain("L2-IN-A", 5, 6, 0.36, 10.5, "-350m 1#进风联巷"));
        br.add(plain("L2-IN-B", 5, 7, 0.40, 10.5, "-350m 2#进风联巷"));
        br.add(plain("L2-IN-C", 5, 8, 0.33, 12.0, "-350m 柴油硐室进风联巷"));
        br.add(face("L2-ST1", 6, 9, 4.80, 11.0, "-350m 1#采场工作面", "FACE-3"));
        br.add(plain("L2-CUT1", 6, 9, 1.20, 8.5, "-350m 1#穿脉旁路（可设风窗）"));
        br.add(face("L2-ST2", 7, 9, 5.30, 10.0, "-350m 2#采场工作面", "FACE-4"));
        br.add(plain("L2-CUT2", 7, 9, 1.30, 8.5, "-350m 2#穿脉旁路（可设风窗）"));
        br.add(face("L2-DSL", 8, 9, 1.85, 16.0, "-350m 柴油装载硐室", "FACE-5"));
        br.add(plain("L2-DSL-BP", 8, 9, 0.45, 9.0, "-350m 柴油硐室并联旁路（可设风窗）"));

        // ---------- -500m 中段：两组并联（1 采场 + 1 独头掘进） ----------
        br.add(plain("L3-IN-A", 10, 11, 0.44, 10.0, "-500m 1#进风联巷"));
        br.add(plain("L3-IN-B", 10, 12, 0.48, 10.0, "-500m 掘进面进风联巷"));
        br.add(face("L3-ST1", 11, 13, 6.10, 9.5, "-500m 1#采场工作面", "FACE-6"));
        br.add(plain("L3-CUT1", 11, 13, 1.50, 8.0, "-500m 1#穿脉旁路（可设风窗）"));
        br.add(face("L3-HEAD", 12, 13, 7.40, 8.5, "-500m 深部掘进工作面（局扇压入）", "FACE-7"));
        br.add(plain("L3-HD-CUT", 12, 13, 1.80, 8.0, "-500m 掘进面回风联巷旁路（可设风窗）"));
        // 中段间联络斜坡道（增加网络环复杂度，亦为备用风路）
        br.add(plain("RP-1", 1, 5, 0.90, 9.5, "-200~-350m 斜坡道"));
        br.add(plain("RP-2", 5, 10, 1.05, 9.0, "-350~-500m 斜坡道"));

        // ---------- 主扇特性曲线 ----------
        FanCurve fanCurve = FanCurve.poly("F-MAIN", "回风井主扇 K40-6-No19",
                3200.0, 0.0, -0.012);
        fanCurve.ratedQ = 75;
        fanCurve.ratedH = 2525;
        m.fans.put(fanCurve.id, fanCurve);

        // ---------- 工作面需风参数（人数/炸药/柴油三准则取最大，见 FaceRequirement）----------
        // 需风量对齐网络自然配风能力并留适度节流空间，风窗处于健康调节区间
        m.faces.put("FACE-1", new FaceRequirement("FACE-1", "-200m 1#采场", 125, 8, 20));
        m.faces.put("FACE-2", new FaceRequirement("FACE-2", "-200m 2#采场", 115, 8, 18));
        m.faces.put("FACE-3", new FaceRequirement("FACE-3", "-350m 1#采场", 65, 6, 30));
        m.faces.put("FACE-4", new FaceRequirement("FACE-4", "-350m 2#采场", 62, 6, 25));
        FaceRequirement f5 = new FaceRequirement("FACE-5", "-350m 柴油装载硐室", 4, 0, 94);
        m.faces.put("FACE-5", f5);
        m.faces.put("FACE-6", new FaceRequirement("FACE-6", "-500m 1#采场", 75, 6, 20));
        FaceRequirement f7 = new FaceRequirement("FACE-7", "-500m 深部掘进面", 69, 6, 0);
        f7.minVelocity = 0.3;
        m.faces.put("FACE-7", f7);

        m.validate();
        return m;
    }

    private static Branch plain(String id, int u, int v, double r, double area, String name) {
        return new Branch(id, u, v, r, area, name);
    }

    private static Branch face(String id, int u, int v, double r, double area,
                               String name, String faceId) {
        Branch b = new Branch(id, u, v, r, area, name);
        b.faceId = faceId;
        return b;
    }
}
