package com.qingling.vent.regulation;

import com.qingling.vent.calc.DemandCalculator;
import com.qingling.vent.model.Edge;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WindowPlacement;
import com.qingling.vent.model.WorkingFace;
import com.qingling.vent.solver.NetworkSolver;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.HashSet;
import java.util.Set;

/**
 * 调节风窗优化器。
 *
 * <p>问题：选择若干巷道设置调节风窗（连续开口面积），使全部工作面实测风量
 * Q_f ≥ 需求目标 Q*_f，且主扇轴功率 P_main = Σ H·Q/η 最小。调节方案不唯一。</p>
 *
 * <p>算法（非线性探针 + 二分定径 + 功耗精简 + 多策略）：</p>
 * <ol>
 *   <li>无调节基线解算，计算各工作面缺口；</li>
 *   <li>用回路雅可比灵敏度 |∂Q_f/∂R_e| 对候选巷道粗排（注意：近平衡对角风路中
 *       目标分支流量接近 0，二次律导数趋零，解析灵敏度会数值失真，因此只用作候选池筛选）；</li>
 *   <li>对候选池中的每条巷道施加一个探针风阻，调用完整非线性解算器实测目标面风量
 *       变化（直接证据，能正确处理近平衡风路的强非线性重分配）；</li>
 *   <li>按策略选择杠杆最大的候选，用二分法在 [当前 R, 当前 R+范围] 上求使目标面
 *       达标的最小附加风阻，落窗后重新解算；每轮一个窗，逐轮处理最缺工作面；</li>
 *   <li>把期望附加风阻映射为可施工开口面积，用实际风阻重新解算（权威结果）；</li>
 *   <li>坐标下降精简：逐窗尝试增大开口/拆除，在仍满足全部约束的方案中接受主扇功率最低者；</li>
 *   <li>用 4 种策略生成多套方案，去重后按主扇功率排序，返回最优与备选。</li>
 * </ol>
 */
public final class WindowOptimizer {

    private final MineNetwork net;
    private final NetworkSolver solver;
    private final WindowFormula windowFormula;
    private final List<FaceDemand> demands;
    private final Map<String, FaceDemand> demandById = new HashMap<>();

    public WindowOptimizer(MineNetwork net, NetworkSolver solver) {
        this.net = net;
        this.solver = solver;
        this.windowFormula = new WindowFormula(net.config);
        this.demands = new ArrayList<>();
        for (WorkingFace wf : net.faces) {
            FaceDemand d = DemandCalculator.compute(wf, net.config);
            demands.add(d);
            demandById.put(wf.id, d);
        }
    }

    /** 优化参数。 */
    public static final class Config {
        public int schemeCount = 4;
        public int maxRounds = 70;
        public int maxWindows = 40;
        public double feasibleTolM3s = 1e-4;
        /** 灵敏度粗排候选池大小。 */
        public int probePool = 14;
        /** 探针附加风阻增量。 */
        public double probeIncrementR = 2.0;
        /** 二分定径时单窗总 R 的搜索上限增量。 */
        public double sizingRangeR = 14.0;
        public int bisectionIters = 8;
        public long seed = 20261205L;
        public boolean refine = true;
    }

    public OptimizationResult optimize(Config cfg) {
        long t0 = System.currentTimeMillis();
        OptimizationResult out = new OptimizationResult();
        out.demands = demands;

        SolveResult baseline = solver.solve(solver.newOptions());
        out.baseline = baseline;
        double basePower = baseline.mainFanShaftPowerKw(net);

        String[] policies = {"LEVERAGE", "DISTRICT", "SURPLUS", "SEEDED"};
        int n = Math.min(cfg.schemeCount, policies.length);
        for (int pi = 0; pi < n; pi++) {
            RegulationScheme sch = runGreedy(policies[pi], cfg, baseline, pi);
            finalizeScheme(sch, cfg);
            if (!sch.feasible) {
                repairScheme(sch, cfg);
                finalizeScheme(sch, cfg);
            }
            if (cfg.refine && sch.feasible) {
                refineScheme(sch, cfg);
                finalizeScheme(sch, cfg);
            }
            sch.powerDeltaKw = sch.mainFanPowerKw - basePower;
            out.schemes.add(sch);
        }

        Map<String, RegulationScheme> dedup = new LinkedHashMap<>();
        for (RegulationScheme sch : out.schemes) {
            String sig = signature(sch) + (sch.feasible ? "#ok" : "#bad");
            dedup.putIfAbsent(sig, sch);
        }
        out.schemes.clear();
        out.schemes.addAll(dedup.values());
        out.schemes.sort(Comparator
                .comparing((RegulationScheme s) -> s.feasible ? 0 : 1)
                .thenComparingDouble(s -> s.mainFanPowerKw));
        for (RegulationScheme sch : out.schemes) {
            sch.powerDeltaKw = sch.mainFanPowerKw - basePower;
        }
        out.best = out.schemes.stream().filter(s -> s.feasible).findFirst().orElse(null);
        out.elapsedMs = System.currentTimeMillis() - t0;
        out.note = out.best == null
                ? "未能在搜索预算内得到全部工作面达标的方案（可能总风量/主扇能力不足，建议增大主扇或复核需风指标）"
                : "生成 " + out.schemes.size() + " 套方案；推荐方案主扇轴功率 "
                + String.format("%.1f kW，无调节基线 %.1f kW（%+.1f kW）",
                out.best.mainFanPowerKw, basePower, out.best.powerDeltaKw);
        return out;
    }

    // ------------------------------------------------------------------
    // 探针 + 二分贪婪构造
    // ------------------------------------------------------------------

    private RegulationScheme runGreedy(String policy, Config cfg, SolveResult baseline, int policyIndex) {
        RegulationScheme sch = new RegulationScheme();
        sch.policy = policy;
        sch.description = policyDescription(policy);
        sch.diagnostics.add("策略=" + policy);

        Map<String, Double> winR = sch.holdWinR;
        double[] warmQ = baseline.flows.clone();
        int distinctWindows = 0;
        Random rnd = new Random(cfg.seed + policyIndex * 7919L);

        // 最优检查点：以“相对缺口平方和 + 微小窗数惩罚”为评分，保存迄今最好的 R 图，
        // 防止后期为连锁失配的工作面追逐弱探针而过度调节（死亡螺旋）。
        Map<String, Double> bestMap = new LinkedHashMap<>(winR);
        double bestScore = deficitScore(baseline, cfg);

        for (int round = 0; round < cfg.maxRounds; round++) {
            if (winR.size() >= cfg.maxWindows) {
                sch.diagnostics.add("达到最大风窗支路数 " + cfg.maxWindows);
                break;
            }
            SolveResult res = solveWith(winR, warmQ);
            warmQ = res.flows;
            sch.solved = res;

            List<Unmet> unmet = unmetFaces(res, cfg);
            if (unmet.isEmpty()) {
                sch.feasible = true;
                bestMap = new LinkedHashMap<>(winR);
                bestScore = 0;
                sch.diagnostics.add("第 " + round + " 轮全部工作面达标");
                break;
            }
            double score = deficitScore(res, cfg) + 1e-4 * winR.size();
            if (score < bestScore) {
                bestScore = score;
                bestMap = new LinkedHashMap<>(winR);
            }
            unmet.sort(Comparator.comparingDouble((Unmet u) -> u.relDeficit).reversed());

            boolean applied = false;
            for (Unmet target : unmet) {
                WorkingFace face = net.face(target.faceId);
                int fe = net.edgeIndex(face.edgeId);
                double qNow = target.q;
                double faceY = edgeMidY(net.edge(face.edgeId));

                // 灵敏度粗排候选池
                double[][] sens = solver.sensitivityMatrix(res, new int[]{fe}, winR);
                List<Integer> pool = new ArrayList<>();
                for (int e = 0; e < net.edges.size(); e++) {
                    Edge edge = net.edges.get(e);
                    if (!edge.regulable) {
                        continue;
                    }
                    double x = winR.getOrDefault(edge.id, 0.0);
                    if (x >= windowFormula.maxResistance() - 1e-6) {
                        continue; // 该窗已开到最小开口（R 到顶）
                    }
                    pool.add(e);
                }
                pool.sort(Comparator.comparingDouble((Integer e) -> Math.abs(sens[0][e])).reversed());
                if (pool.size() > cfg.probePool) {
                    pool = new ArrayList<>(pool.subList(0, cfg.probePool));
                }

                // 探针试验（真实非线性解算）
                List<Probe> probes = new ArrayList<>();
                for (int e : pool) {
                    Edge edge = net.edges.get(e);
                    String eid = edge.id;
                    double x = winR.getOrDefault(eid, 0.0);
                    double rProbe = Math.min(windowFormula.maxResistance(), x + cfg.probeIncrementR);
                    if (rProbe <= x + 1e-9) {
                        continue;
                    }
                    Map<String, Double> trial = new LinkedHashMap<>(winR);
                    trial.put(eid, rProbe);
                    SolveResult pr = solveWith(trial, res.flows);
                    double qp = Math.abs(pr.flows[fe]);
                    Probe p = new Probe(e, eid, rProbe, qp, qp - qNow,
                            (qp - qNow) / (rProbe - x), edgeMidY(edge), Math.abs(pr.flows[e]));
                    probes.add(p);
                }
                double minGain = Math.max(0.08, 0.05 * target.deficit);
                probes.removeIf(p -> p.dQ < minGain); // 剔除弱探针，防止追逐噪声式调节
                if (probes.isEmpty()) {
                    continue; // 尝试下一个缺口面
                }

                Probe chosen = selectProbe(policy, probes, faceY, rnd);

                // 二分定径：求使目标面达标的最小总 R
                String eid = chosen.eid;
                double xCur = winR.getOrDefault(eid, 0.0);
                double lo = xCur;
                double hi = Math.min(windowFormula.maxResistance(), xCur + cfg.sizingRangeR);
                SolveResult hiRes = solveWith(withR(winR, eid, hi), res.flows);
                double qHi = Math.abs(hiRes.flows[fe]);
                double starR;
                SolveResult starRes;
                if (qHi >= target.target - cfg.feasibleTolM3s) {
                    double hiQ = qHi;
                    SolveResult hiR = hiRes;
                    for (int it = 0; it < cfg.bisectionIters; it++) {
                        double mid = 0.5 * (lo + hi);
                        SolveResult mr = solveWith(withR(winR, eid, mid), res.flows);
                        double qm = Math.abs(mr.flows[fe]);
                        if (qm >= target.target - cfg.feasibleTolM3s) {
                            hi = mid;
                            hiR = mr;
                        } else {
                            lo = mid;
                        }
                    }
                    starR = hi;
                    starRes = hiR;
                } else {
                    // 到搜索上限仍不达标：先加到上限，后续轮次可继续增大或用其他窗联合解决
                    starR = hi;
                    starRes = hiRes;
                }

                boolean isNew = xCur <= 1e-9;
                winR.put(eid, starR);
                if (isNew) {
                    distinctWindows++;
                }
                warmQ = starRes.flows;
                sch.diagnostics.add(String.format(
                        "r%02d %s(Q %.2f->%.2f/T %.2f) %s R=%.2f (探针杠杆 %.3f, 策略 %s)%s",
                        round, target.faceId, qNow, Math.abs(starRes.flows[fe]), target.target,
                        eid, starR, chosen.leverage, policy,
                        qHi < target.target ? " [未达径向上限]" : ""));
                applied = true;
                break; // 每轮只落一个窗，下轮重新全局评估
            }

            if (!applied) {
                sch.unmet.add("所有缺口面均无有效探针候选");
                sch.diagnostics.add("第 " + round + " 轮无可施加窗口，停止");
                break;
            }
        }

        if (!sch.feasible) {
            // 回退到搜索过程中评分最好的检查点，避免返回后期过度调节的状态
            sch.holdWinR = new LinkedHashMap<>(bestMap);
            sch.diagnostics.add(String.format(
                    "未在预算内完全达标，回退最优检查点（缺口评分 %.4f，风窗支路 %d）",
                    bestScore, bestMap.size()));
        }
        SolveResult last = sch.solved != null ? sch.solved : baseline;
        for (Unmet u : unmetFaces(last, cfg)) {
            sch.unmet.add(u.faceId + String.format(" Q=%.2f<T=%.2f", u.q, u.target));
        }
        sch.diagnostics.add("构造结束：风窗支路=" + sch.holdWinR.size() + "，收敛=" + last.converged
                + "，maxLoopRes=" + String.format("%.2e", last.maxLoopResidual) + " Pa");
        return sch;
    }

    /** 方案质量评分：各面相对缺口平方和（0 即全部达标）。 */
    private double deficitScore(SolveResult res, Config cfg) {
        double s = 0;
        for (Unmet u : unmetFaces(res, cfg)) {
            s += u.relDeficit * u.relDeficit;
        }
        return s;
    }

    private Probe selectProbe(String policy, List<Probe> probes, double targetFaceY, Random rnd) {
        // 所有策略都以“探针实测杠杆”为主排序，策略差异只在近优候选内做加权/轮换，
        // 保证各策略都沿真实非线性增益方向调节（避免解析灵敏度在近平衡区失真）。
        List<Probe> byLeverage = new ArrayList<>(probes);
        byLeverage.sort(Comparator.comparingDouble((Probe p) -> p.leverage).reversed());
        double topLev = byLeverage.get(0).leverage;
        switch (policy) {
            case "DISTRICT": {
                return probes.stream()
                        .filter(p -> p.leverage >= 0.5 * topLev)
                        .max(Comparator.comparingDouble((Probe p) ->
                                p.leverage * (1.0 + 2.0 * Math.max(0.0,
                                        1.0 - Math.abs(p.midY - targetFaceY) / 260.0))))
                        .orElse(byLeverage.get(0));
            }
            case "SURPLUS": {
                return probes.stream()
                        .filter(p -> p.leverage >= 0.5 * topLev)
                        .max(Comparator.comparingDouble((Probe p) ->
                                p.dQ * (1.0 + Math.min(p.edgeFlow / 18.0, 3.0))))
                        .orElse(byLeverage.get(0));
            }
            case "SEEDED": {
                int k = Math.min(3, byLeverage.size());
                return byLeverage.get(rnd.nextInt(k));
            }
            case "LEVERAGE":
            default:
                return byLeverage.get(0);
        }
    }

    private SolveResult solveWith(Map<String, Double> added, double[] warm) {
        NetworkSolver.Options o = solver.newOptions();
        o.addedResistance = added;
        o.initialFlows = warm;
        return solver.solve(o);
    }

    private Map<String, Double> withR(Map<String, Double> base, String eid, double r) {
        Map<String, Double> m = new LinkedHashMap<>(base);
        m.put(eid, r);
        return m;
    }

    private static double edgeMidY(Edge e) {
        return (e.y1 + e.y2) / 2.0;
    }

    // ------------------------------------------------------------------
    // 方案定稿（R -> 开口面积 -> 实际 R 重解算）
    // ------------------------------------------------------------------

    private void finalizeScheme(RegulationScheme sch, Config cfg) {
        Map<String, Double> wanted = sch.holdWinR;
        Map<String, Double> actualMap = new LinkedHashMap<>();
        sch.windows.clear();
        double totalR = 0;
        for (Map.Entry<String, Double> en : wanted.entrySet()) {
            String eid = en.getKey();
            double wantedR = en.getValue();
            if (wantedR <= 1e-4) {
                continue;
            }
            Edge edge = net.edge(eid);
            double[] pw = windowFormula.mapToPhysicalWindow(wantedR, edge.areaM2);
            double area = pw[0];
            double rAct = pw[1];
            actualMap.put(eid, rAct);
            sch.windows.add(new WindowPlacement(eid, edge.name, edge.type, area, rAct, edge.r));
            totalR += rAct;
        }
        sch.windows.sort(Comparator.comparingDouble((WindowPlacement w) -> w.addedResistance).reversed());
        sch.totalAddedResistance = totalR;

        SolveResult res = solveWith(actualMap, sch.solved == null ? null : sch.solved.flows);
        sch.solved = res;
        List<Unmet> unmet = unmetFaces(res, cfg);
        sch.feasible = unmet.isEmpty();
        sch.unmet.clear();
        for (Unmet u : unmet) {
            sch.unmet.add(u.faceId + String.format(" Q=%.2f<T=%.2f", u.q, u.target));
        }
        sch.mainFanPowerKw = res.mainFanShaftPowerKw(net);
        sch.totalFanPowerKw = res.totalShaftPowerKw();
        sch.holdWinR = actualMap;
    }

    // ------------------------------------------------------------------
    // 功耗感知坐标下降精简
    // ------------------------------------------------------------------

    /**
     * 功耗/调节强度精简：对每扇窗先试拆除；不能拆除则在 [0, 当前 R] 上二分求
     * “保持全部工作面达标”的最小附加风阻。多轮扫描以处理窗间耦合。
     * 精简只减不增，得到每个方案结构下最小的调节强度（通常也对应最低功耗代价）；
     * 方案间再按主扇轴功率排序选优。
     */
    private void refineScheme(RegulationScheme sch, Config cfg) {
        Map<String, Double> rMap = new LinkedHashMap<>(sch.holdWinR);
        for (int pass = 0; pass < 3; pass++) {
            boolean changed = false;
            List<String> eids = new ArrayList<>(rMap.keySet());
            eids.sort(Comparator.comparingDouble((String id) -> rMap.getOrDefault(id, 0.0)).reversed());
            for (String eid : eids) {
                double rCur = rMap.get(eid);

                // 1) 试完全拆除
                Map<String, Double> without = new LinkedHashMap<>(rMap);
                without.remove(eid);
                SolveResult tr = solveWith(without, sch.solved.flows);
                if (tr.converged && unmetFaces(tr, cfg).isEmpty()) {
                    rMap.remove(eid);
                    sch.solved = tr;
                    changed = true;
                    sch.diagnostics.add(String.format("精简拆除 %s（原 R=%.3f），Pmain=%.1f kW",
                            eid, rCur, tr.mainFanShaftPowerKw(net)));
                    continue;
                }

                // 2) 二分求最小可行 R
                double lo = 0.0;
                double hi = rCur;
                SolveResult hiRes = sch.solved; // rCur 对应当前可行解
                for (int it = 0; it < 7; it++) {
                    double mid = 0.5 * (lo + hi);
                    Map<String, Double> trial = new LinkedHashMap<>(rMap);
                    trial.put(eid, mid);
                    SolveResult mr = solveWith(trial, sch.solved.flows);
                    if (mr.converged && unmetFaces(mr, cfg).isEmpty()) {
                        hi = mid;
                        hiRes = mr;
                    } else {
                        lo = mid;
                    }
                }
                if (hi < rCur - 1e-4) {
                    rMap.put(eid, hi);
                    sch.solved = hiRes;
                    changed = true;
                    sch.diagnostics.add(String.format("精简缩窗 %s: R %.3f->%.3f, Pmain=%.1f kW",
                            eid, rCur, hi, hiRes.mainFanShaftPowerKw(net)));
                }
            }
            if (!changed) {
                break;
            }
        }
        sch.holdWinR = rMap;
    }

    // ------------------------------------------------------------------
    // 尾差修复：定稿后仍有少量面欠风时，从当前 R 图继续探针-二分调节
    // ------------------------------------------------------------------

    private void repairScheme(RegulationScheme sch, Config cfg) {
        Map<String, Double> rMap = sch.holdWinR; // 直接在定稿实际 R 图上调节
        Random rnd = new Random(cfg.seed + 991L + sch.policy.hashCode() * 31L);
        for (int iter = 0; iter < 60; iter++) {
            SolveResult res = solveWith(rMap, sch.solved == null ? null : sch.solved.flows);
            sch.solved = res;
            List<Unmet> unmet = unmetFaces(res, cfg);
            if (unmet.isEmpty()) {
                sch.feasible = true;
                sch.diagnostics.add("修复阶段第 " + iter + " 轮全部达标");
                return;
            }
            unmet.sort(Comparator.comparingDouble((Unmet u) -> u.relDeficit).reversed());
            boolean applied = false;
            for (Unmet target : unmet) {
                WorkingFace face = net.face(target.faceId);
                int fe = net.edgeIndex(face.edgeId);
                double faceY = edgeMidY(net.edge(face.edgeId));

                double[][] sens = solver.sensitivityMatrix(res, new int[]{fe}, rMap);
                List<Integer> pool = new ArrayList<>();
                for (int e = 0; e < net.edges.size(); e++) {
                    Edge edge = net.edges.get(e);
                    if (!edge.regulable) {
                        continue;
                    }
                    String eid = edge.id;
                    double x = rMap.getOrDefault(eid, 0.0);
                    if (x >= windowFormula.maxResistance() - 1e-6) {
                        continue;
                    }
                    if (!rMap.containsKey(eid) && rMap.size() >= cfg.maxWindows) {
                        continue; // 窗数到上限后只调已有窗
                    }
                    pool.add(e);
                }
                pool.sort(Comparator.comparingDouble((Integer e) -> Math.abs(sens[0][e])).reversed());
                if (pool.size() > cfg.probePool) {
                    pool = new ArrayList<>(pool.subList(0, cfg.probePool));
                }

                List<Probe> probes = new ArrayList<>();
                for (int e : pool) {
                    String eid = net.edges.get(e).id;
                    double x = rMap.getOrDefault(eid, 0.0);
                    double rProbe = Math.min(windowFormula.maxResistance(), x + cfg.probeIncrementR);
                    if (rProbe <= x + 1e-9) {
                        continue;
                    }
                    Map<String, Double> trial = new LinkedHashMap<>(rMap);
                    trial.put(eid, rProbe);
                    SolveResult pr = solveWith(trial, res.flows);
                    double qp = Math.abs(pr.flows[fe]);
                    probes.add(new Probe(e, eid, rProbe, qp, qp - target.q,
                            (qp - target.q) / (rProbe - x), edgeMidY(net.edges.get(e)),
                            Math.abs(pr.flows[e])));
                }
                double minGain = Math.max(0.05, 0.05 * target.deficit);
                probes.removeIf(p -> p.dQ < minGain);
                if (probes.isEmpty()) {
                    continue;
                }
                Probe chosen = selectProbe("LEVERAGE", probes, faceY, rnd);
                String eid = chosen.eid;
                double xCur = rMap.getOrDefault(eid, 0.0);
                double lo = xCur;
                double hi = windowFormula.maxResistance();
                SolveResult hiRes = solveWith(withR(rMap, eid, hi), res.flows);
                double qHi = Math.abs(hiRes.flows[fe]);
                SolveResult starRes = hiRes;
                double starR = hi;
                if (qHi >= target.target - cfg.feasibleTolM3s) {
                    for (int it = 0; it < cfg.bisectionIters + 2; it++) {
                        double mid = 0.5 * (lo + hi);
                        SolveResult mr = solveWith(withR(rMap, eid, mid), res.flows);
                        if (Math.abs(mr.flows[fe]) >= target.target - cfg.feasibleTolM3s) {
                            hi = mid;
                            starRes = mr;
                        } else {
                            lo = mid;
                        }
                    }
                    starR = hi;
                }
                rMap.put(eid, starR);
                sch.diagnostics.add(String.format("repair r%02d %s(Q=%.2f/T=%.2f) %s R=%.2f",
                        iter, target.faceId, target.q, target.target, eid, starR));
                applied = true;
                break;
            }
            if (!applied) {
                sch.diagnostics.add("修复阶段第 " + iter + " 轮无有效调节，停止");
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private List<Unmet> unmetFaces(SolveResult res, Config cfg) {
        List<Unmet> list = new ArrayList<>();
        for (WorkingFace wf : net.faces) {
            FaceDemand d = demandById.get(wf.id);
            double q = res.faceFlow(wf, net);
            double target = d.target;
            if (q < target - cfg.feasibleTolM3s) {
                double deficit = target - q;
                list.add(new Unmet(wf.id, q, target, deficit, deficit / Math.max(target, 1e-9)));
            }
        }
        return list;
    }

    private String signature(RegulationScheme sch) {
        List<String> keys = new ArrayList<>();
        for (WindowPlacement w : sch.windows) {
            keys.add(w.edgeId + "@" + String.format("%.2f", w.openingAreaM2));
        }
        keys.sort(String::compareTo);
        return String.join("|", keys);
    }

    private String policyDescription(String p) {
        return switch (p) {
            case "LEVERAGE" -> "探针实测杠杆最大：对候选巷逐一加探针窗并全网络解算，选目标面增益最大者";
            case "DISTRICT" -> "同中段就近加权：在实测杠杆基础上优先缺口工作面同中段巷道";
            case "SURPLUS" -> "富余大流量支路优先：按目标面实测增量并偏好大流量短路支路";
            case "SEEDED" -> "确定性多样选择：在探针增益前三中按固定种子轮换，产生不同方案";
            default -> p;
        };
    }

    private static final class Unmet {
        final String faceId;
        final double q;
        final double target;
        final double deficit;
        final double relDeficit;

        Unmet(String faceId, double q, double target, double deficit, double relDeficit) {
            this.faceId = faceId;
            this.q = q;
            this.target = target;
            this.deficit = deficit;
            this.relDeficit = relDeficit;
        }
    }

    private static final class Probe {
        final int edgeIndex;
        final String eid;
        final double rTotal;
        final double qAfter;
        final double dQ;
        final double leverage;
        final double midY;
        final double edgeFlow;

        Probe(int edgeIndex, String eid, double rTotal, double qAfter, double dQ,
              double leverage, double midY, double edgeFlow) {
            this.edgeIndex = edgeIndex;
            this.eid = eid;
            this.rTotal = rTotal;
            this.qAfter = qAfter;
            this.dQ = dQ;
            this.leverage = leverage;
            this.midY = midY;
            this.edgeFlow = edgeFlow;
        }
    }
}
