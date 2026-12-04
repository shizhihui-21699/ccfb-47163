# 金属矿山井下通风网络解算与调节风窗优化服务（Java 17，零外部依赖）

面向金属矿山（虚构中型矿“青岭铁矿”）的井下通风网络**解算服务**：输入几百条巷道的风阻、
节点连接与主扇特性曲线，自动完成——

- 每个节点**风量平衡**（Kirchhoff 电流定律，残差 ~1e-13 m³/s）；
- 每个独立回路**风压降闭合**（Kirchhoff 电压定律，残差 ~1e-11 Pa），回路空间阻尼牛顿迭代
  （Hardy Cross 的牛顿形式，含经典 Hardy Cross 回退）；
- **主扇工作点** = 风机特性曲线 H(Q) 与网络总阻力曲线 H_sys(Q) 的交点（扫描法独立互证）；
- 各采掘工作面需风量按**人数 / 一次炸药量 / 柴油设备功率**分别计算并取最大值；
- 不达标时自动给出**调节风窗布置位置与开口面积**，使全部工作面达标且主扇轴功率最低；
  多策略生成**多套互不相同的可行方案**（调节方案不唯一），并做功耗/调节强度精简；
- **反风演习**工况：主扇反转特性 + 有符号流量，全网络风流整体反向解算（实测 238/238 分支反向）；
- 内置 JDK `HttpServer` REST 服务 + 单文件可视化仪表盘（网络 SVG、特性/阻力曲线、达标表、方案对比）。

> 数据全部为算法验证用虚构数据（`data/qingling-mine.json`，由 `tools/generate_mine.py` 确定性生成）。
> 公式系数采用金属非金属矿山通风设计的常用工程取值，实际工程须以实测风阻、风机铭牌曲线与现行规程标定。

---

## 1. 快速开始

需要 JDK 17+（本机 Homebrew OpenJDK 17 位于 `/opt/homebrew/opt/openjdk@17`；若 `java` 不在 PATH，
`build.sh` 会自动使用该路径，也可 `export JAVA_HOME=/path/to/jdk17`）。

```bash
# 1) 编译 + 运行 62 项自检（公式、解析单回路、278 分支大数据集、优化、反风、HTTP）
./build.sh test

# 2) 端到端演示：解算 + 优化 + 反风，产出 output/通风解算报告.md 与 JSON
./run.sh demo
# 等价于：
java -Dfile.encoding=UTF-8 -cp build/classes com.qingling.vent.Main demo data/qingling-mine.json

# 3) 启动 REST 服务 + 仪表盘（默认 8080；若端口被占用可换端口）
./run.sh serve 39123
# 浏览器打开 http://localhost:39123/
```

也支持 Gradle / Maven：

```bash
gradle compileJava            # 已验证 Gradle 9.9 + JDK 17 release
gradle selfTest               # 运行自检
gradle run --args='demo'      # 端到端演示
gradle run --args='serve 8080'
mvn -q compile                # （本机未装 mvn，pom.xml 已提供）
```

演示产物（`output/`）：

| 文件 | 内容 |
|---|---|
| `通风解算报告.md` | 完整中文报告：需风量表、基线工作点、风窗明细、40 面核验、反风统计 |
| `optimization.json` | 4 策略优化结果与全部风窗方案 |
| `baseline-solve.json` | 基线全部分支流量、风机点、工作面状态、系统曲线扫描点 |
| `reverse.json` | 反风演习统计 |

---

## 2. REST API

服务启动后（`Main serve [port] [mine.json]`）：

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/health` | 健康检查与矿井规模 |
| GET | `/api/mine` | 网络输入（节点/边/风机曲线/工作面与三类需风参数） |
| POST | `/api/solve` | 解算。Body：`{"reverse":false,"curve":true,"flows":true,"windows":[{"edgeId":"E_HAUL_L0_4","openingAreaM2":1.2}],"addedResistance":{"E_CONN_W_L0":2.0}}` |
| POST | `/api/optimize` | 调风优化。Body：`{"schemes":4}` → 多方案（约 1~2 s） |
| POST | `/api/reverse` | 反风演习。Body：`{"withPlan":true}`（复用最近优化的推荐方案） |
| GET | `/` | 可视化仪表盘（原生 JS + SVG + Canvas，无外部 CDN 依赖） |

示例：

```bash
curl -s localhost:8080/api/solve -d '{"curve":true}' -H 'Content-Type: application/json' | jq .
curl -s localhost:8080/api/optimize -d '{"schemes":4}' -H 'Content-Type: application/json' | jq '.schemes[0]'
```

Java 嵌入式调用（不经过 HTTP）：

```java
VentilationService svc = VentilationService.loadFile(Path.of("data/qingling-mine.json"));
SolveResult base = svc.baseline();                 // 基线
OptimizationResult opt = svc.optimize(4);          // 多方案
RegulationScheme best = opt.best;                  // 推荐（功率最低可行）
ReverseReport rev = svc.reverseDrill(best);        // 反风演习
```

---

## 3. 数学模型与算法

### 3.1 网络方程

- 分支（巷道）参考方向 `from → to`，有符号风量 `q`（m³/s）。二次阻力律（Atkinson）：

  \[
  h_e(q)=R_e\,q\,|q|-H_{f,e}(q),\qquad H_f(q)=c_0+c_1q+c_2q^2
  \]

  其中 `R_e` 为风阻（N·s²/m⁸）；风机升压沿安装方向为正。调节风窗作为串联附加阻力
  `R_eff = R_road + R_w`。

- **节点连续**：`A q = 0`（每条边在尾节点 +q、头节点 −q）。
- **回路闭合**：对 BFS 支撑树的每条弦构造基本回路，回路-分支符号矩阵 `S`（±1/0）：

  \[
  F_l(q)=\sum_e S_{le}\,h_e(q_e)=0,\quad l=1\dots L,\; L=m-n+1
  \]

  本矿 `m=278, n=219, L=60`。

### 3.2 回路空间阻尼牛顿解算（`solver/NetworkSolver.java`）

1. BFS 生成支撑树与 60 个基本回路；弦流量赋种子初值后用**树叶消元**求树支流量，
   保证初值严格满足节点平衡；
2. 回路修正量 λ 空间牛顿迭代：`J = S·diag(h′_e)·Sᵀ`，`h′_e = 2R_e|q_e| − H′_f(q)`，
   LU（部分主元）解 `J Δλ = −F`，回退线搜索（Armijo 型残差下降）；
3. 牛顿停滞时回退经典 **Hardy Cross** 逐回路修正（阻尼 0.9，Gauss-Seidel 即时更新）；
4. 收敛后沿支撑树恢复节点压力（大气节点 p=0），输出风机工作点、平衡/闭合残差；
5. 同一雅可比用于**灵敏度** `∂q_target/∂R_edge`（风窗优化候选筛选）；
6. `scanSystemCurve` 用**固定风机流量的节点压力牛顿**扫描网络总阻力曲线
   `H_sys(Q)`，与风机曲线二分求交——与回路解算结果精确互证（自检中交点误差 <2%）。

有符号流量 + 风机反转曲线语义（`H_along_rev(q) = −H_rev(−q)`）使反风工况无需改拓扑即可求解，
流量自然整体反号。

### 3.3 工作面需风量（`calc/DemandCalculator.java`）

\[
Q_{人}=4.0\,N/60\quad(\text{m}^3/\text{s}),\qquad
Q_{药}=\frac{25\,A}{t}/60,\qquad
Q_{柴}=\frac{3.6\,P}{60}
\]

`Q_target = max(Q_人, Q_药, Q_柴) × safetyFactor`。系数集中在 JSON `meta.demand`，
可按企业规程覆盖。虚构数据中三种控制因素各有代表性工作面（如 F_ST_0_4 炸药控制、
F_ST_1_5 人数控制、F_ST_0_3 柴油控制）。

### 3.4 调节风窗模型（`regulation/WindowFormula.java`）

薄壁孔口/调节窗工程经验式（与文献 `R_c ≈ 0.81/S_c²` 同形）：

\[
R_w = K/S_w^2,\quad K\approx \rho/(2C_d^2)\approx 1.0,\qquad
S_w=\sqrt{K/R_w}
\]

开口限幅 `[0.25, 6.0] m²` 且不超过巷道断面 95%；单窗最大附加 R=K/S_min²=16。

### 3.5 风窗优化（`regulation/WindowOptimizer.java`）

这是一个含连续变量（窗面积）与非线性网络约束的组合优化问题，全局 MILP/NLP 代价高。
服务采用**工程上可靠的灵敏度引导 + 非线性探针 + 二分定径 + 精简 + 多策略**启发式：

1. 基线解算，按相对缺口排序工作面；
2. 用解析灵敏度 `|∂Q_f/∂R_e|` 粗排候选巷道（近平衡对角风路中目标分支流量接近 0、
   二次律导数趋零，解析灵敏度会失真——故只用于候选池筛选）；
3. 对候选池逐条施加**探针风阻**并调用完整非线性解算器，实测目标面增益
   （直接证据，能正确处理近平衡风路的强重分配）；弱探针过滤；
4. 按策略选候选（`LEVERAGE` 最大实测杠杆 / `DISTRICT` 同中段就近加权 /
   `SURPLUS` 大流量短路支路偏好 / `SEEDED` 高杠杆前三固定种子轮换）；
5. **二分法**求使目标面达标的最小总附加 R，映射为开口面积后用实际 R 重新解算（权威结果）；
6. 最优检查点回退，防止后期为连锁失配面追逐弱探针而过度调节；
7. 尾差修复（统一最大杠杆规则）补齐少量残缺口；
8. **精简**：逐窗试拆除 / 在 `[0,R]` 二分求保持 40 面全达标的最小 R，多轮扫描解耦；
9. 4 策略方案去重，按主扇轴功率升序返回，`best` 为推荐方案。

每个返回方案都经过完整网络解算验证（自检断言 40/40 达标、残差 <1e-3 Pa、面积在限幅内、
至少 2 套风窗签名不同的可行方案）。

### 3.6 反风演习

`service/VentilationService.reverseDrill` 一次计算三工况：正向基线、主扇反转（风窗旁路）、
主扇反转 + 推荐风窗；统计 `|Q_fwd|≥0.5 m³/s` 分支的符号翻转比例与幅值比中位数。
风窗是对称局部阻力，正反向阻力规律相同，不影响反向闭合。

---

## 4. 虚构矿井数据

`data/qingling-mine.json`（由 `tools/generate_mine.py` 确定性生成，种子固定）：

| 要素 | 设定 |
|---|---|
| 规模 | 5 个中段（+1300~+1100 m），年产约 150 万 t 中型矿 |
| 节点 / 分支 / 独立回路 | **219 / 278 / 60**（“几百条巷道”） |
| 井筒 | 副井、主井（箕斗）、折返斜坡道（进风）；回风井 + 1# 主扇（抽出式） |
| 中段网络 | 每中段运输/回风大巷各 8 段、6 个采场贯穿风流路径（穿脉→工作面→切割巷→回风天井）、东西 2 个掘进面（风筒+局扇独立回路）、东西端联络巷、三条井筒/斜坡道石门 |
| 工作面 | **40 个**：30 采场 + 10 掘进；人数 7~16、炸药 14~56 kg/次、柴油 0~140 kW |
| 风机 | 主扇虚构多项式曲线 `H=4073−1.8Q−0.03Q²`（工作点 ~172 m³/s、~2872 Pa、~619 kW）+ 10 台局扇（曲线按各掘进面三因素目标风量标定） |
| 风阻 | 由摩擦公式 `R=αLU/S³` 推算后乘尺度系数并加稳定 ±6% 非均匀扰动（含局部阻力与真实异质性） |
| 可调风窗巷道 | 200 条（井筒、风机分支、风筒、工作面自身分支标记 `regulable=false`） |

重新生成 / 修改数据：

```bash
python3 -I tools/generate_mine.py     # 重新生成 data/qingling-mine.json 并打印需风概览
./build.sh                              # 重新编译并把数据拷入 classpath
```

替换为真实矿井数据时，保持 JSON schema（见 `io/MineJsonLoader.java` 与 `ApiViews.mineJson`）
即可，服务与算法无需改动；也可直接用 `MineJsonLoader.fromJson(Map)` 接入其他数据源。
`tools/scratch/` 下有开发期数值诊断小程序（`Scratch`、`Debug2`、`OptScratch`，默认包，
不参与正式构建）。

---

## 5. 实测结果摘要（本仓库当前数据，`./build.sh test` 可复现）

- 自检：**62 passed / 0 failed**。
- 基线：7 次牛顿迭代收敛；节点平衡最大残差 **1.1e-13 m³/s**；回路闭合最大残差 **3.0e-11 Pa**；
  压力扫描交点与回路解算完全一致（Q=172.3、H=2872）。
- 基线达标工作面 **16/40**，24 个采场因梯级网络近平衡对角风路 + 端联络巷短路而欠风
  （中部矿块曾低至 0.06~0.17 m³/s，目标 6~8.4 m³/s）；10 个局扇掘进面全部达标。
- 优化（~1.4 s，4 策略）：返回 **2 套全达标且布置不同的方案**（另有近可行备选）；
  推荐 `LEVERAGE` 方案 **29 道风窗**，施加后 **40/40 工作面达标**，
  主扇轴功率 **608.7 kW（基线 618.6 kW，−10.0 kW）**，方案解算回路残差 1e-11 Pa。
  典型强调节支路为各中段运输/回风大巷相邻段（开口 0.27~0.7 m²），其余为 0.4~4.3 m² 的
  精细调节窗；报告中列出全部 29 道窗的位置/面积/附加风阻与逐面核验。
- 反风演习：**238/238 个有效分支 100% 反向**，风量幅值比中位数 **0.94**；
  主扇反风工况 Q=162.3 m³/s、H=2545 Pa、558 kW，三工况均收敛。
- HTTP 冒烟：health/mine/solve/optimize/reverse/仪表盘全部 200。

> 说明：本启发式优化以“可行方案中主扇功率最低”为排序目标，并以最小调节强度精简；
> 它不声称全局数学最优（连续窗面积 + 非线性网络为非凸问题）。多策略 + 检查点 + 精简
> 保证了结果工程可用、可复现（固定随机种子）且方案多样。若需严格全局最优，可在本服务
> 之上接入 MINLP/NLP 求解器（如将 `NetworkSolver` 作为黑盒 oracle）或改用目标风量分配 +
> 回路线性化的两阶段法。

---

## 6. 目录结构

```
workspace/
├── build.sh                  # 零依赖构建 + 自检（JDK17，主路径）
├── run.sh                    # demo / serve 便捷脚本
├── build.gradle / settings.gradle / pom.xml
├── README.md
├── data/qingling-mine.json   # 虚构矿输入（生成器产物）
├── tools/generate_mine.py    # 确定性数据生成器
├── tools/scratch/            # 开发期数值诊断（不参与构建）
├── output/                    # demo 产物（报告/JSON，gitignore）
└── src/
    ├── main/java/com/qingling/vent/
    │   ├── Main.java                  # CLI：demo / serve
    │   ├── model/                     # Node/Edge/Fan/FanCurve/WorkingFace/Demand/结果/方案
    │   ├── json/Json.java             # 零依赖 JSON 解析与序列化
    │   ├── io/MineJsonLoader.java     # JSON → MineNetwork
    │   ├── calc/DemandCalculator.java # 三因素需风量
    │   ├── solver/
    │   │   ├── DenseLU.java           # 高斯消元
    │   │   └── NetworkSolver.java     # 回路牛顿 + Hardy Cross + 灵敏度 + 曲线扫描
    │   ├── regulation/
    │   │   ├── WindowFormula.java      # 风窗面积↔风阻
    │   │   └── WindowOptimizer.java   # 探针-二分贪婪 + 修复 + 精简 + 多策略
    │   ├── service/
    │   │   ├── VentilationService.java# 服务门面（CLI/HTTP 共用）
    │   │   └── ReverseReport.java
    │   ├── cli/DemoReport.java       # Markdown 报告
    │   └── web/
    │       ├── ApiViews.java          # JSON 视图
    │       └── VentilationHttpServer.java
    ├── main/resources/web/index.html  # 可视化仪表盘
    └── test/java/com/qingling/vent/SelfTest.java  # 62 项自检（main 运行，非 JUnit）
```

## 7. 集成到实际系统的建议

- 作为微服务：`VentilationService` 是纯 Java 门面，可直接被 Spring Boot `@Service` 包装为
  REST（替换 `VentilationHttpServer`），或用 GraalVM native-image 打包；
- 数据接入：把现场通风 CAD/三维模型导出为同 schema JSON，或实现 `MineNetwork` 构建器；
  风阻建议用实测风阻/阻力测定值替换摩擦公式推算值；
- 风机曲线可用实测工况点（多项式/分段插值；`FanCurve` 目前为多项式，扩展点清晰）；
- 优化器可加约束：风窗数量上限、特定巷道禁设窗、最小风速/最高风速校验、多主扇/多风机协同、
  风机变频转速作为额外控制量；
- 反风预案可扩展为反风风门联动拓扑（部分分支旁路/短路）的显式场景。
