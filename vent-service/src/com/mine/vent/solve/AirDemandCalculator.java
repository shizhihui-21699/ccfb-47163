package com.mine.vent.solve;

import com.mine.vent.model.Branch;
import com.mine.vent.model.FaceRequirement;
import com.mine.vent.model.MineData;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 采掘工作面需风量计算：人员、炸药排烟、柴油设备三个准则取最大，
 * 乘备用系数后写入对应支路的固定风量。
 */
public class AirDemandCalculator {

    private final MineData mine;

    public AirDemandCalculator(MineData mine) {
        this.mine = mine;
    }

    public static class Entry {
        public FaceRequirement.Demand demand;
        public double area;
    }

    public Map<String, Entry> apply() {
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Branch br : mine.branches) {
            if (br.faceId == null) continue;
            FaceRequirement req = mine.faces.get(br.faceId);
            if (req == null) {
                throw new IllegalStateException("支路 " + br.id + " 引用了不存在的工作面 " + br.faceId);
            }
            FaceRequirement.Demand d = req.compute(br.area);
            // 正常工况重算需风量；反风数据的固定风量已按反风率折减并保持正值，不覆盖
            br.fixed = true;
            if (!mine.reversedNetwork) {
                br.fixedQ = d.required;
            }
            Entry e = new Entry();
            e.demand = d;
            e.area = br.area;
            out.put(br.faceId, e);
        }
        return out;
    }
}
