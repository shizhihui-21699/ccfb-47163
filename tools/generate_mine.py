#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
生成虚构中型金属矿山“青岭铁矿”的通风网络输入数据 data/qingling-mine.json。

拓扑（示意平面坐标 x/y 仅用于可视化，风阻 R 由摩擦公式 R = α L U / S^3 推算）：
  - 地表大气节点 N_ATM；副井(进风)、主井(进风/箕斗)、斜坡道(柴油设备进风)、
    回风井(井口装 1# 主扇，抽出式) 四个井口；
  - 5 个中段，每中段：运输大巷 + 回风大巷（各 8 段）、6 个采场贯穿风流路径
    （穿脉→采场工作面→切割巷→回风天井）、东西 2 个掘进工作面（风筒+局扇独立回路）、
    东西端联络巷、与三条井筒/斜坡道的马头门连接；
  - 30 个采矿工作面 + 10 个掘进工作面 = 40 个需风工作面；
  - 分支约 280 条、节点约 220 个、独立回路约 60 个。

运行：python3 tools/generate_mine.py
"""
import json
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "data", "qingling-mine.json")

# 风阻整体尺度：摩擦公式只计沿程阻力，实际网络还含局部阻力（转弯、分叉、设备、
# 喷锚粗糙等），统一放大以得到中型矿真实的网络等效阻力量级（标定后 R_eq≈0.1）。
R_SCALE = 24.0

nodes = []
edges = []
fans = []
faces = []


def add_node(nid, name, kind, x, y, elev=0.0):
    nodes.append({
        "id": nid, "name": name, "kind": kind,
        "elevation": round(elev, 1), "x": round(x, 1), "y": round(y, 1),
    })


def _stable_jitter(eid):
    """由边 id 生成稳定的 ±6% 风阻非均匀系数（模拟真实巷道粗糙/断面/局部阻力差异，
    同时避免完全对称梯级网络的近零压差退化）。"""
    h = 0
    for ch in eid:
        h = (h * 131 + ord(ch)) % 1000003
    return 0.94 + 0.12 * ((h % 1000) / 999.0)  # [0.94, 1.06]


def add_edge(eid, name, fr, to, etype, length, area, alpha=0.012,
             regulable=False, face_id=None, r=None):
    if r is None:
        if etype in ("intake_shaft", "return_shaft"):
            perimeter = 2.0 * math.sqrt(math.pi * area)  # 圆形井筒
        else:
            perimeter = 4.0 * math.sqrt(area)          # 近似矩形/三心拱
        r = alpha * length * perimeter / (area ** 3)
    r = r * R_SCALE * _stable_jitter(eid)  # 尺度标定 + 非均匀扰动
    e = {
        "id": eid, "name": name, "from": fr, "to": to, "type": etype,
        "length": round(length, 1), "area": round(area, 2),
        "r": round(r, 6), "regulable": bool(regulable),
    }
    if face_id:
        e["faceId"] = face_id
    edges.append(e)
    return e


def add_fan(fid, name, edge_id, c0, c1, c2, eta=0.78, qmin=0.0, qmax=220.0,
            motor_kw=0.0, reverse=None):
    f = {
        "id": fid, "name": name, "edgeId": edge_id, "motorPowerKw": motor_kw,
        "curve": {"c0": round(c0, 2), "c1": round(c1, 3), "c2": round(c2, 5),
                  "eta": eta, "qMin": qmin, "qMax": qmax},
    }
    if reverse is not None:
        f["reverseCurve"] = {
            "c0": round(reverse[0], 2), "c1": round(reverse[1], 3),
            "c2": round(reverse[2], 5), "eta": reverse[3] if len(reverse) > 3 else eta,
            "qMin": qmin, "qMax": qmax,
        }
    fans.append(f)


def add_face(fid, name, edge_id, kind, workers, blast_kg, blast_min, diesel_kw):
    faces.append({
        "id": fid, "name": name, "edgeId": edge_id, "kind": kind,
        "workers": int(workers), "blastKg": round(blast_kg, 1),
        "blastVentMinutes": blast_min, "dieselKw": round(diesel_kw, 1),
    })


# ---------------------------------------------------------------- 地表与井筒
SX, SK, RT, RP = 120.0, 250.0, 1320.0, 40.0
SURF_Y = 60.0
add_node("N_ATM", "地表大气（通风边界）", "atmosphere", 700.0, 18.0, 1350.0)
add_node("N_AUX_TOP", "副井井口（人员材料进风）", "surface", SX, SURF_Y, 1350.0)
add_node("N_SKIP_TOP", "主井井口（箕斗提升）", "surface", SK, SURF_Y, 1350.0)
add_node("N_RET_TOP", "回风井井口（主扇出风）", "surface", RT, SURF_Y, 1350.0)
add_node("N_RAMP_TOP", "斜坡道井口（无轨设备进风）", "surface", RP, SURF_Y, 1350.0)

add_edge("E_SURF_AUX", "地表→副井井口", "N_ATM", "N_AUX_TOP", "surface_link",
         60, 30.0, alpha=0.004, r=0.0025)
add_edge("E_SURF_SKIP", "地表→主井井口", "N_ATM", "N_SKIP_TOP", "surface_link",
         60, 26.0, alpha=0.004, r=0.003)
add_edge("E_SURF_RAMP", "地表→斜坡道井口", "N_ATM", "N_RAMP_TOP", "surface_link",
         80, 22.0, alpha=0.005, r=0.003)
# 主扇分支：回风井井口 → 大气，风机沿该方向升压；分支含风机/扩散器自身阻力（已含尺度）
add_edge("E_FAN_MAIN", "1#主扇（抽出式，含扩散器）", "N_RET_TOP", "N_ATM", "fan",
         12, 24.0, r=0.002, regulable=False)
# 主扇特性曲线（虚构轴流式主扇）：H(Q)=4073-1.8Q-0.03Q²，
# 与标定后网络总阻力曲线交于 Q≈170 m³/s、H≈2900 Pa（轴功率≈620 kW，匹配 630kW 电机）。
add_fan("F_MAIN_1", "1#主扇（FKZ-No.24 轴流，虚构）", "E_FAN_MAIN",
        c0=4073.0, c1=-1.8, c2=-0.030, eta=0.80, qmin=60, qmax=210, motor_kw=630,
        reverse=(3460.0, -1.5, -0.0255, 0.74))

LEVELS = 5
Y0, DY = 250.0, 240.0
XJ = [360.0 + j * 110.0 for j in range(9)]  # 运输/回风大巷 9 个节点，8 段
LEVEL_NAMES = ["一中段(+1300m)", "二中段(+1250m)", "三中段(+1200m)",
              "四中段(+1150m)", "五中段(+1100m)"]

# 每个中段 6 个矿块的典型作业剖面（按矿块位置固定角色，各中段略有波动）：
# (人数基数, 炸药kg基数, 柴油功率kW, 角色说明)
BLOCK_PROFILE = [
    (9,  22.0,   0.0, "电耙出矿小型采场（人数/炸药控制）"),
    (10, 26.0,  55.0, "柴油铲运机中型采场"),
    (12, 34.0, 100.0, "柴油LHD大型采场"),
    (14, 40.0, 130.0, "重型柴油采场（大LHD+运矿卡车）"),
    (8,  52.0,   0.0, "大爆破采场（炸药量控制）"),
    (11, 30.0,  90.0, "柴油铲运机中型采场"),
]

for k in range(LEVELS):
    yk = Y0 + k * DY
    elev = 1300.0 - 50.0 * k
    ln = f"L{k}"

    # ---- 井筒分段节点与分支 ----
    add_node(f"N_AUX_{ln}", f"副井{LEVEL_NAMES[k]}车场", "shaft_station", SX, yk, elev)
    add_node(f"N_SKIP_{ln}", f"主井{LEVEL_NAMES[k]}车场", "shaft_station", SK, yk, elev)
    add_node(f"N_RET_{ln}", f"回风井{LEVEL_NAMES[k]}石门", "shaft_station", RT, yk, elev)

    if k == 0:
        add_edge(f"E_SH_AUX_0", "副井井身段(地表-一中段)", "N_AUX_TOP", f"N_AUX_{ln}",
                 "intake_shaft", 62, 25.0, alpha=0.011)
        add_edge(f"E_SH_SKIP_0", "主井井身段(地表-一中段)", "N_SKIP_TOP", f"N_SKIP_{ln}",
                 "intake_shaft", 62, 22.0, alpha=0.012)
        add_edge(f"E_SH_RET_0", "回风井井身段(地表-一中段)", "N_RET_TOP", f"N_RET_{ln}",
                 "return_shaft", 62, 26.0, alpha=0.010)
    else:
        prev = f"L{k-1}"
        add_edge(f"E_SH_AUX_{k}", f"副井井身段-{LEVEL_NAMES[k]}", f"N_AUX_{prev}", f"N_AUX_{ln}",
                 "intake_shaft", 52, 25.0, alpha=0.011)
        add_edge(f"E_SH_SKIP_{k}", f"主井井身段-{LEVEL_NAMES[k]}", f"N_SKIP_{prev}", f"N_SKIP_{ln}",
                 "intake_shaft", 52, 22.0, alpha=0.012)
        add_edge(f"E_SH_RET_{k}", f"回风井井身段-{LEVEL_NAMES[k]}", f"N_RET_{prev}", f"N_RET_{ln}",
                 "return_shaft", 52, 26.0, alpha=0.010)

    # ---- 斜坡道（折返式）节点与分支 ----
    add_node(f"N_RAMP_{ln}", f"斜坡道{LEVEL_NAMES[k]}接口", "ramp", RP, yk, elev)
    if k == 0:
        add_edge("E_RAMP_TOP", "斜坡道井口段", "N_RAMP_TOP", f"N_RAMP_{ln}",
                 "ramp", 170, 20.0, alpha=0.012)
    if k < LEVELS - 1:
        ym = (yk + Y0 + (k + 1) * DY) / 2.0
        add_node(f"N_RAMP_M{k}", f"斜坡道折返点{k+1}", "ramp", 170.0, ym, elev - 25.0)
        add_edge(f"E_RAMP_{k}a", f"斜坡道下行段{k+1}-a", f"N_RAMP_{ln}", f"N_RAMP_M{k}",
                 "ramp", 150, 20.0, alpha=0.012)
        add_edge(f"E_RAMP_{k}b", f"斜坡道下行段{k+1}-b", f"N_RAMP_M{k}", f"N_RAMP_L{k+1}",
                 "ramp", 150, 20.0, alpha=0.012)

    # ---- 运输大巷 / 回风大巷节点与分段 ----
    for j, xj in enumerate(XJ):
        add_node(f"N_H_{ln}_{j}", f"{LEVEL_NAMES[k]}运输大巷节点{j}",
                 "drift_junction", xj, yk, elev)
        add_node(f"N_R_{ln}_{j}", f"{LEVEL_NAMES[k]}回风大巷节点{j}",
                 "drift_junction", xj, yk + 100.0, elev)
    for j in range(8):
        add_edge(f"E_HAUL_{ln}_{j}", f"{LEVEL_NAMES[k]}运输大巷段{j+1}",
                 f"N_H_{ln}_{j}", f"N_H_{ln}_{j+1}", "level_haulage",
                 110, 17.0, alpha=0.010, regulable=True)
        add_edge(f"E_RET_{ln}_{j}", f"{LEVEL_NAMES[k]}回风大巷段{j+1}",
                 f"N_R_{ln}_{j}", f"N_R_{ln}_{j+1}", "level_return",
                 110, 15.0, alpha=0.011, regulable=True)

    # ---- 井筒/斜坡道/大巷之间的石门与马头门连接 ----
    add_edge(f"E_ST_AUX_{ln}", f"副井{LEVEL_NAMES[k]}马头门", f"N_AUX_{ln}", f"N_H_{ln}_0",
             "station_drift", 95, 18.0, alpha=0.012, regulable=True)
    add_edge(f"E_ST_SKIP_{ln}", f"主井{LEVEL_NAMES[k]}石门", f"N_SKIP_{ln}", f"N_H_{ln}_0",
             "station_drift", 115, 16.0, alpha=0.012, regulable=True)
    add_edge(f"E_ST_RAMP_{ln}", f"斜坡道{LEVEL_NAMES[k]}联络巷", f"N_RAMP_{ln}", f"N_H_{ln}_0",
             "station_drift", 150, 18.0, alpha=0.012, regulable=True)
    add_edge(f"E_ST_RET_{ln}", f"{LEVEL_NAMES[k]}回风石门", f"N_R_{ln}_8", f"N_RET_{ln}",
             "station_drift", 85, 18.0, alpha=0.011, regulable=True)

    # ---- 东西端联络巷（构成中段环形网络） ----
    add_edge(f"E_CONN_W_{ln}", f"{LEVEL_NAMES[k]}西端联络巷", f"N_H_{ln}_0", f"N_R_{ln}_0",
             "connector", 95, 12.0, alpha=0.013, regulable=True)
    add_edge(f"E_CONN_E_{ln}", f"{LEVEL_NAMES[k]}东端联络巷", f"N_H_{ln}_8", f"N_R_{ln}_8",
             "connector", 95, 12.0, alpha=0.013, regulable=True)

    # ---- 6 个采场贯穿风流路径：H_j -> 穿脉 -> 采场工作面 -> 切割巷 -> 回风天井 -> R_j ----
    for b in range(6):
        j = b + 1
        xj = XJ[j]
        bid = f"{ln}_B{b}"
        add_node(f"N_P1_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}穿脉节点", "block",
                 xj, yk + 26.0, elev)
        add_node(f"N_P2_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}采场节点", "block",
                 xj + 34.0, yk + 52.0, elev - 2.0)
        add_node(f"N_P3_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}回风天井底", "block",
                 xj, yk + 76.0, elev - 4.0)

        face_id = f"F_ST_{k}_{b}"
        add_edge(f"E_XC_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}穿脉巷道",
                 f"N_H_{ln}_{j}", f"N_P1_{bid}", "crosscut",
                 55, 11.0, alpha=0.013, regulable=True)
        add_edge(f"E_WF_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}采场工作面",
                 f"N_P1_{bid}", f"N_P2_{bid}", "stope_face",
                 42, 9.0, alpha=0.014, regulable=False, face_id=face_id)
        add_edge(f"E_CR_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}切割联络巷",
                 f"N_P2_{bid}", f"N_P3_{bid}", "cut_roadway",
                 30, 9.0, alpha=0.014, regulable=True)
        add_edge(f"E_RS_{bid}", f"{LEVEL_NAMES[k]}矿块{b+1}回风天井",
                 f"N_P3_{bid}", f"N_R_{ln}_{j}", "return_raise",
                 48, 7.5, alpha=0.016, regulable=True)

        workers = BLOCK_PROFILE[b][0] + (k % 3) - 1            # 人数 7..15 波动
        blast = BLOCK_PROFILE[b][1] + 4.0 * ((k + b) % 4)      # 炸药量小幅波动
        diesel = BLOCK_PROFILE[b][2] + (10.0 * (k % 2) if BLOCK_PROFILE[b][2] > 0 else 0.0)
        add_face(face_id, f"{LEVEL_NAMES[k]} {b+1}号采场", f"E_WF_{bid}", "stope",
                 workers, blast, 25.0, diesel)

    # ---- 2 个掘进工作面（压入式局扇 + 风筒，与掘进巷道构成独立小回路） ----
    for side, (jnode, fx, fy, tag, dlen, flen, workers, blast, diesel) in enumerate([
        (0, 250.0, yk - 70.0, "W", 140.0, 150.0, 10 + (k % 4), 20.0 + 6 * (k % 3), 70.0 + 20 * (k % 2)),
        (8, 1150.0, yk - 70.0, "E", 120.0, 130.0, 8 + ((k + 1) % 5), 16.0 + 8 * (k % 4), 55.0 + 25 * (k % 3)),
    ]):
        fid = f"F_D{tag}_{k}"
        fnid = f"N_DF_{tag}_{k}"
        jid = f"N_H_{ln}_{jnode}"
        add_node(fnid, f"{LEVEL_NAMES[k]}{'西' if tag=='W' else '东'}部掘进工作面",
                 "face", fx, fy, elev - 6.0)
        eh = f"E_DH_{tag}_{k}"
        ed = f"E_DD_{tag}_{k}"
        h_edge = add_edge(eh, f"{LEVEL_NAMES[k]}{'西' if tag=='W' else '东'}部掘进巷道",
                          jid, fnid, "development", dlen, 8.5, alpha=0.015,
                          regulable=False, face_id=fid, r=None)
        # 风筒（圆形，直径约 1.0 m，S≈0.8）
        d_area = 0.8
        d_perim = 2.0 * math.sqrt(math.pi * d_area)
        r_duct = 0.02 * flen * d_perim / (d_area ** 3)
        d_edge = add_edge(ed, f"{LEVEL_NAMES[k]}{'西' if tag=='W' else '东'}部局扇风筒",
                          jid, fnid, "duct", flen, d_area, r=r_duct, regulable=False)

        # 按三因素公式估算目标风量，局扇曲线“恰好”把工作点放在目标×1.15 附近
        q_person = 4.0 * workers / 60.0
        q_blast = 25.0 * blast / 25.0 / 60.0
        q_diesel = 3.6 * diesel / 60.0
        q_need = max(q_person, q_blast, q_diesel)
        q_want = q_need * 1.15
        r_loop = h_edge["r"] + d_edge["r"]  # 均已含 R_SCALE 标定
        h_star = r_loop * q_want * q_want
        slope = 180.0  # Pa/(m3/s)，局扇曲线 H = c0 - slope*Q
        c0_aux = h_star + slope * q_want
        add_fan(f"F_AUX_{tag}_{k}",
                f"{LEVEL_NAMES[k]}{'西' if tag=='W' else '东'}部掘进局扇(2×11kW虚构)",
                ed, c0=c0_aux, c1=-slope, c2=0.0, eta=0.70,
                qmin=0.3, qmax=9.0, motor_kw=11.0)
        add_face(fid, f"{LEVEL_NAMES[k]}{'西' if tag=='W' else '东'}部掘进工作面",
                 eh, "development", workers, blast, 25.0, diesel)


# ---------------------------------------------------------------- 组装输出
mine = {
    "meta": {
        "name": "青岭铁矿（虚构中型金属矿山）",
        "code": "QL-IRON-2026-FICTION",
        "description": (
            "本数据为算法验证用虚构矿山：年产约150万吨的中型地下金属矿，5个中段，"
            "副井/主井/斜坡道进风、回风井抽出式主扇；30个采场+10个掘进工作面。"
            "所有巷道风阻、风机曲线、设备参数均为虚构，仅用于通风网络解算与调风优化验证。"
        ),
        "airDensity": 1.2,
        "demand": {
            "personM3MinPerPerson": 4.0,
            "blastCoeff": 25.0,
            "dieselM3MinPerKw": 3.6,
            "safetyFactor": 1.0,
        },
        "window": {"k": 1.0, "minArea": 0.25, "maxArea": 6.0},
    },
    "nodes": nodes,
    "edges": edges,
    "fans": fans,
    "faces": faces,
}

os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w", encoding="utf-8") as f:
    json.dump(mine, f, ensure_ascii=False, indent=1)

# 控制台摘要
reg = sum(1 for e in edges if e["regulable"])
print(f"wrote {OUT}")
print(f"nodes={len(nodes)} edges={len(edges)} fans={len(fans)} faces={len(faces)} regulable={reg}")
# 需风量概览
for fc in faces:
    qp = 4.0 * fc["workers"] / 60
    qb = 25.0 * fc["blastKg"] / fc["blastVentMinutes"] / 60
    qd = 3.6 * fc["dieselKw"] / 60
    q = max(qp, qb, qd)
    dom = "人" if q == qp else ("药" if q == qb else "柴")
    print(f"  {fc['id']:10s} {fc['kind']:11s} N={fc['workers']:2d} A={fc['blastKg']:5.1f} "
          f"P={fc['dieselKw']:6.1f} Qneed={q:6.2f} m3/s ({dom})")
