package com.mine.vent.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 一个矿井通风网络的完整输入数据。 */
public class MineData {
    public String mineName;
    public int nodeCount;
    public List<Branch> branches = new ArrayList<>();
    public Map<String, FanCurve> fans = new HashMap<>();
    public Map<String, FaceRequirement> faces = new HashMap<>();

    /** 大气密度 kg/m³，标准空气 1.2，高原矿可改。 */
    public double airDensity = 1.2;

    /** 标记本数据为反风网络（支路已整体反向），用于结果达标判定与报告。 */
    public boolean reversedNetwork = false;

    public Branch branch(String id) {
        for (Branch b : branches) if (b.id.equals(id)) return b;
        return null;
    }

    public void validate() {
        if (nodeCount <= 0) throw new IllegalArgumentException("nodeCount 必须为正");
        boolean[] used = new boolean[nodeCount];
        for (Branch b : branches) {
            if (b.u < 0 || b.v < 0 || b.u >= nodeCount || b.v >= nodeCount)
                throw new IllegalArgumentException("支路 " + b.id + " 节点编号越界");
            if (b.u == b.v) throw new IllegalArgumentException("支路 " + b.id + " 不能自环");
            if (b.r < 0) throw new IllegalArgumentException("支路 " + b.id + " 风阻不能为负");
            used[b.u] = true;
            used[b.v] = true;
            if (b.fanId != null && !fans.containsKey(b.fanId))
                throw new IllegalArgumentException("支路 " + b.id + " 引用了不存在的风机 " + b.fanId);
        }
        for (int i = 0; i < nodeCount; i++)
            if (!used[i]) throw new IllegalArgumentException("节点 " + i + " 未与任何支路连接");
        if (fans.isEmpty()) throw new IllegalArgumentException("网络至少需要一台主扇");
    }
}
