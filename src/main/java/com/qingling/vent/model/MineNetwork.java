package com.qingling.vent.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一个矿井的完整通风网络输入：节点、巷道分支、风机、需风工作面与计算参数。
 * 数据来自 data/qingling-mine.json（虚构中型金属矿“青岭铁矿”）。
 */
public final class MineNetwork {

    public final String name;
    public final String code;
    public final String description;
    public final DemandConfig config;

    public final List<Node> nodes = new ArrayList<>();
    public final List<Edge> edges = new ArrayList<>();
    public final List<Fan> fans = new ArrayList<>();
    public final List<WorkingFace> faces = new ArrayList<>();

    private final Map<String, Node> nodeById = new LinkedHashMap<>();
    private final Map<String, Edge> edgeById = new LinkedHashMap<>();
    private final Map<String, Fan> fanById = new LinkedHashMap<>();
    private final Map<String, WorkingFace> faceById = new LinkedHashMap<>();

    public MineNetwork(String name, String code, String description, DemandConfig config) {
        this.name = name;
        this.code = code;
        this.description = description;
        this.config = config == null ? DemandConfig.defaults() : config;
    }

    public void addNode(Node n) {
        nodes.add(n);
        nodeById.put(n.id, n);
    }

    public void addEdge(Edge e) {
        edges.add(e);
        edgeById.put(e.id, e);
    }

    public void addFan(Fan f) {
        fans.add(f);
        fanById.put(f.id, f);
    }

    public void addFace(WorkingFace f) {
        faces.add(f);
        faceById.put(f.id, f);
    }

    public Node node(String id) {
        return nodeById.get(id);
    }

    public Edge edge(String id) {
        return edgeById.get(id);
    }

    public Fan fan(String id) {
        return fanById.get(id);
    }

    public WorkingFace face(String id) {
        return faceById.get(id);
    }

    public Map<String, Node> nodeMap() {
        return Collections.unmodifiableMap(nodeById);
    }

    public Map<String, Edge> edgeMap() {
        return Collections.unmodifiableMap(edgeById);
    }

    /** 主扇（type=fan 且为网络总回风动力的大风机）；数据中第一个非局扇风机。 */
    public Fan mainFan() {
        for (Fan f : fans) {
            Edge e = edgeById.get(f.edgeId);
            if (e != null && "fan".equals(e.type) && !f.id.startsWith("F_AUX")) {
                return f;
            }
        }
        return fans.isEmpty() ? null : fans.get(0);
    }

    public int edgeIndex(String edgeId) {
        for (int i = 0; i < edges.size(); i++) {
            if (edges.get(i).id.equals(edgeId)) {
                return i;
            }
        }
        return -1;
    }

    public int nodeIndex(String nodeId) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).id.equals(nodeId)) {
                return i;
            }
        }
        return -1;
    }
}
