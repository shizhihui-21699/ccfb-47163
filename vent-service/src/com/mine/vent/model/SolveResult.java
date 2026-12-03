package com.mine.vent.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一次完整解算的结果。 */
public class SolveResult {
    public boolean converged;
    public int iterations;
    public double finalResidual;
    public boolean reversed;

    /** 支路风量/压降结果，key=branchId。 */
    public static class BranchState {
        public String branchId;
        public String name;
        public double q;           // m³/s，带符号
        public double qAbs;
        public double velocity;    // m/s
        public double h;           // 支路总压降 Pa（沿参考方向）
        public double rReg;        // 调节风窗附加风阻
        public double regArea;     // 风窗开窗面积 m²
        public String fanId;
        public String faceId;
    }

    public List<BranchState> branchStates = new ArrayList<>();

    public static class FanState {
        public String fanId;
        public String name;
        public double q;              // 工作点风量 m³/s
        public double h;              // 工作点压头 Pa
        public double efficiency;     // 给定/估算效率
        public double shaftPowerKw;   // 轴功率 kW = QH/(1000η)
        public double annualEnergyMwh;// 年耗电量 MWh（按年运行小时）
        public boolean onCurve;       // 工作点是否落在特性曲线上
    }

    public Map<String, FanState> fanStates = new LinkedHashMap<>();

    public static class FaceState {
        public String faceId;
        public String name;
        public double requiredQ;
        public double actualQ;
        public boolean satisfied;
        public String governing;
    }

    public Map<String, FaceState> faceStates = new LinkedHashMap<>();

    /** 调节方案条目。 */
    public static class Regulator {
        public String branchId;
        public String name;
        public String faceId;          // 服务的工作面
        public double rReg;            // 附加风阻 N·s²/m⁸
        public double headLossPa;      // 调节阻力造成的压损
        public double windowArea;      // 建议开窗面积 m²
        public double roadwayArea;
        public double q;
    }

    public List<Regulator> regulators = new ArrayList<>();
    public double totalRegulatorLossPa;
    public double totalFanPowerKw;

    /** 备选调节位置（同一工作面的等效方案）。 */
    public Map<String, List<Regulator>> alternatives = new LinkedHashMap<>();

    public List<String> warnings = new ArrayList<>();

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("converged", converged);
        m.put("iterations", iterations);
        m.put("finalResidual", finalResidual);
        m.put("reversed", reversed);
        m.put("branchStates", branchStates);
        m.put("fanStates", new ArrayList<>(fanStates.values()));
        m.put("faceStates", new ArrayList<>(faceStates.values()));
        m.put("regulators", regulators);
        m.put("alternatives", alternatives);
        m.put("totalRegulatorLossPa", totalRegulatorLossPa);
        m.put("totalFanPowerKw", totalFanPowerKw);
        m.put("warnings", warnings);
        return m;
    }
}
