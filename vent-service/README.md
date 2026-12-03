# 金属矿山井下通风网络解算服务（Java）

纯 JDK 实现的矿井通风网络求解服务，零第三方依赖，支持网络解算、按需供风的
调节风窗设计、主扇工作点求解与反风演习校核。自带一个虚构中型金属矿
「宏岭铁矿」示例网络（20 节点 / 36 巷道 / 7 个采掘工作面）。

## 一、解决的工程问题

| 难点 | 本服务的处理 |
| --- | --- |
| 每个节点风量平衡（质量守恒） | 生成树 + 基本回路矩阵，树支流量由弦流量代数还原，恒满足 A·q=0 |
| 每个回路风压闭合（能量守恒） | 弦流量为未知量的牛顿-拉夫逊法，雅可比含风机导数 |
| 只能迭代求解 | 阻尼限幅的 Newton-Raphson，二次收敛，示例 9 次迭代到 1e-13 Pa |
| 主扇工作点 = 特性曲线 ∩ 网络阻力 | 风机曲线直接进支路压头与雅可比，工作点自动落在交点 |
| 按需风量（人员/炸药/柴油取最大） | 固定风量弦 + 调节风窗联合处理 |
| 不达标时在哪设风窗、开多大 | 同端点并联支路压头匹配，反算附加风阻与孔口开窗面积 |
| 调节方案不唯一 | 每个工作面给出多个等效备选调节位置 |
| 反风演习整体反向 | 支路整体反向建模 + 反风特性曲线（60% 折减），校核反风率 |

## 二、数学模型

支路阻力定律（对正反向流均成立）：

```
h_j = (R_j + rReg_j) · q_j · |q_j|          rReg 为调节风窗附加风阻
```

风机支路：

```
h_j = R_j·q|q| − H_fan(q)                    H_fan 为特性曲线（多项式或表格插值）
```

- 节点平衡：`A·q = 0`（关联矩阵）
- 回路闭合：`B·h = 0`（基本回路矩阵）
- 未知量取余枝（弦）流量，`q_tree = Bᵀ·q_chord` 自动满足节点平衡，
  故只需对自由回路做牛顿迭代；固定风量弦的回路残差由风窗闭合。

风窗按薄壁孔口建模：

```
Q = μ·A_win·√(2·Δh/ρ)  →  rReg = ρ / (2·μ²·A_win²)     μ = 0.65
```

按需风量（`FaceRequirement`）三准则取最大并乘备用系数 1.2：

- 人员：`4 m³/(min·人)`
- 炸药排烟：`25·√(A·N)`
- 柴油设备：`4 m³/(min·kW)`
- 最低风速：`0.25 m/s`（掘进面可提高到 0.3）

## 三、目录结构

```
src/com/mine/vent/
├── model/        Branch / FanCurve / FaceRequirement / MineData / SolveResult
├── util/         Json（零依赖 JSON）、Matrices（高斯消元、最小二乘）
├── solve/
│   ├── GraphInfo.java          生成树、基本回路、关联矩阵
│   ├── NewtonSolver.java       网络牛顿-拉夫逊解算
│   ├── AirDemandCalculator.java 三准则需风量
│   ├── RegulatorDesigner.java  调节风窗设计（压头匹配 + 欠松弛不动点）
│   ├── ReversalService.java    反风演习
│   └── VentService.java        门面编排
├── data/SampleMine.java        虚构示例矿
├── io/MineDataLoader.java      JSON 装载
├── api/VentHttpServer.java     内置 HTTP 服务（JDK HttpServer）
├── Main.java                   CLI 入口
└── SelfTest.java               79 项物理自检
```

## 四、构建与运行

需要 JDK 17+，无需 Maven/Gradle：

```bash
./build.sh

# 自检（节点平衡、回路闭合、风窗物理一致性、反风率等 79 项）
java -ea -cp classes com.mine.vent.SelfTest

# 示例矿完整解算报告
java -cp classes com.mine.vent.Main demo

# 反风演习
java -cp classes com.mine.vent.Main reverse

# 导出/求解 JSON 数据
java -cp classes com.mine.vent.Main export data/mine-sample.json
java -cp classes com.mine.vent.Main solve data/mine-sample.json

# 启动 HTTP 服务（默认 8080）
java -cp classes com.mine.vent.Main serve 8080
```

## 五、HTTP API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/health` | 健康检查 |
| GET | `/api/mine/sample` | 内置示例矿数据 |
| POST | `/api/mine/load` | 装载并校验网络 JSON |
| POST | `/api/demand` | 只算各工作面需风量及控制因素 |
| POST | `/api/solve/natural` | 自然分网（不设计风窗） |
| POST | `/api/solve` | 完整解算 + 风窗设计 |
| POST | `/api/reversal` | 反风演习，body 含 `reverseRatio` 与 `mine` |

快速验证：

```bash
curl -X POST http://localhost:8080/api/solve -d @data/mine-sample.json
```

## 六、输入 JSON 约定

```json
{
  "mineName": "某矿",
  "nodeCount": 20,
  "airDensity": 1.18,
  "branches": [
    {"id": "L1-ST1", "u": 2, "v": 4, "r": 3.2, "area": 14.0,
     "name": "1#采场", "fanId": null, "faceId": "FACE-1"}
  ],
  "fans": {
    "F-MAIN": {"polynomial": true, "a0": 3200, "a1": 0, "a2": -0.012}
  },
  "faces": {
    "FACE-1": {"faceId": "FACE-1", "name": "1#采场",
               "workers": 125, "explosiveKg": 8, "dieselKw": 20}
  }
}
```

- 支路方向 `u→v` 仅作参考，解算流量 `q` 带符号，负值表示反向。
- `fanId` 非空表示该支路装风机；`faceId` 非空表示按需供风工作面。
- 每个工作面应有一条同起终点的并联支路作为可设风窗位置，
  否则该面需采用局扇压入式供风（服务会给出告警）。

## 七、设计取舍与物理约束

- 风窗只能**增加**阻力。若某并联支路自然风阻已高于匹配所需，
  算法会判定风窗不可行并提示降阻/调主扇/局扇，而非给出负面积。
- 调节设计只补足各并联对“不得不加”的节流，不向无关风路附加阻力，
  因此在给定主扇下得到满足全部需风量的最低功耗方案。
- 反风演习保持正常风窗配置，固定风量按反风率折减，校核各面反风率是否达标；
  反风特性曲线无显式数据时按 `ratio²` 近似压头折减。
