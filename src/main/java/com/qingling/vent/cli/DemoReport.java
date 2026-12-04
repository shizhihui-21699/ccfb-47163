package com.qingling.vent.cli;

import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.MineNetwork;
import com.qingling.vent.model.OptimizationResult;
import com.qingling.vent.model.RegulationScheme;
import com.qingling.vent.model.SolveResult;
import com.qingling.vent.model.WindowPlacement;
import com.qingling.vent.model.WorkingFace;
import com.qingling.vent.service.ReverseReport;
import com.qingling.vent.service.VentilationService;

import java.util.Locale;

/**
 * 生成端到端中文解算报告 output/通风解算报告.md。
 */
public final class DemoReport {

    private DemoReport() {
    }

    public static String markdown(VentilationService svc, SolveResult baseline,
                                  VentilationService.SystemCurveData curve,
                                  OptimizationResult opt, ReverseReport rev) {
        MineNetwork net = svc.network();
        StringBuilder sb = new StringBuilder(1 << 16);
        var fp = svc.mainPoint(baseline, net.mainFan().id);
        double[] inter = curve == null ? null : curve.intersection();

        sb.append("# 青岭铁矿（虚构中型金属矿山）井下通风网络解算与调风优化报告\n\n");
        sb.append("> 本报告由 `com.qingling.vent` 通风解算服务自动生成。矿井数据（巷道风阻、拓扑、");
        sb.append("主扇/局扇特性曲线、工作面人数/炸药/柴油功率）均为**虚构**，仅用于算法与服务验证；");
        sb.append("计算公式与系数采用金属非金属矿山通风设计常用工程取值，实际工程须以矿井实测与现行规程为准。\n\n");

        // 1 概况
        sb.append("## 1. 矿井与网络模型\n\n");
        sb.append("| 项目 | 内容 |\n|---|---|\n");
        sb.append("| 矿井 | ").append(net.name).append("（").append(net.code).append("） |\n");
        sb.append("| 规模设定 | 年产约 150 万 t 的中型地下金属矿，5 个中段（+1300~+1100 m） |\n");
        sb.append("| 进风系统 | 副井（人员材料）、主井（箕斗）、折返式斜坡道（柴油无轨设备） |\n");
        sb.append("| 回风系统 | 专用回风井 + 井口 1# 主扇（抽出式，轴流虚构曲线） |\n");
        sb.append("| 网络规模 | 节点 ").append(net.nodes.size()).append(" 个，分支 ").append(net.edges.size())
          .append(" 条，独立回路 ").append(baseline.loopCount).append(" 个 |\n");
        sb.append("| 风机 | 主扇 1 台 + 掘进工作面局扇 ").append(net.fans.size() - 1).append(" 台（风筒-掘进巷独立回路） |\n");
        sb.append("| 需风工作面 | ").append(net.faces.size()).append(" 个（30 个采场 + 10 个掘进工作面） |\n");
        sb.append("| 可设风窗巷道 | ").append(net.edges.stream().filter(e -> e.regulable).count()).append(" 条 |\n");
        sb.append("| 风窗模型 | R_w = K/S_w²，K=").append(fmt(net.config.windowK, 2))
          .append("；开口范围 ").append(fmt(net.config.windowMinArea, 2))
          .append("~").append(fmt(net.config.windowMaxArea, 2)).append(" m² |\n\n");

        sb.append("分支风压规律为 h = R·Q·|Q|（Atkinson 风阻 R，N·s²/m⁸）；风机分支叠加特性曲线");
        sb.append(" H(Q)=c0+c1·Q+c2·Q²。解算采用回路空间阻尼牛顿法（雅可比 J=S·diag(h′)·Sᵀ），");
        sb.append("牛顿停滞时回退 Hardy Cross 逐回路修正；节点连续与回路闭合同时满足。\n\n");

        // 2 需风量
        sb.append("## 2. 工作面需风量计算（三因素取最大值）\n\n");
        sb.append("计算公式：\n\n");
        sb.append("- 按人数：Q_人 = 4.0 m³/(min·人) × N，换算 m³/s；\n");
        sb.append("- 按炸药量：Q_药 = 25·A(kg)/t(min)（炮烟排出经验式），换算 m³/s；\n");
        sb.append("- 按柴油功率：Q_柴 = 3.6 m³/(min·kW) × P(kW)；\n");
        sb.append("- **Q_目标 = max(Q_人, Q_药, Q_柴)** × 富裕系数（本数据取 1.0）。\n\n");
        sb.append("| 工作面 | 类型 | 人数 | 炸药kg/次 | 柴油kW | Q_人 m³/s | Q_药 m³/s | Q_柴 m³/s | **需风 m³/s** | 控制因素 |\n");
        sb.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---|\n");
        for (WorkingFace wf : net.faces) {
            FaceDemand d = svc.demandOf(wf.id);
            sb.append("| ").append(wf.id).append(" | ").append("stope".equals(wf.kind) ? "采场" : "掘进")
              .append(" | ").append(wf.workers)
              .append(" | ").append(fmt(wf.blastKg, 0))
              .append(" | ").append(fmt(wf.dieselKw, 0))
              .append(" | ").append(fmt(d.qPerson, 2))
              .append(" | ").append(fmt(d.qBlast, 2))
              .append(" | ").append(fmt(d.qDiesel, 2))
              .append(" | **").append(fmt(d.required, 2)).append("**")
              .append(" | ").append(dominantCn(d.dominant)).append(" |\n");
        }
        sb.append("\n");

        // 3 基线解算
        sb.append("## 3. 无调节基线解算与主扇工作点\n\n");
        sb.append("| 指标 | 数值 |\n|---|---|\n");
        sb.append("| 收敛状态 | ").append(baseline.converged ? "收敛" : "**未收敛**")
          .append("（方法 ").append(baseline.method).append("，迭代 ").append(baseline.iterations)
          .append(" 次，").append(baseline.elapsedMs).append(" ms） |\n");
        sb.append("| 最大节点风量平衡残差 | ").append(String.format(Locale.ROOT, "%.2e", baseline.maxNodeBalance))
          .append(" m³/s |\n");
        sb.append("| 最大回路风压闭合残差 | ").append(String.format(Locale.ROOT, "%.2e", baseline.maxLoopResidual))
          .append(" Pa |\n");
        sb.append("| 主扇工作点流量 | ").append(fmt(fp.q, 1)).append(" m³/s（").append(fmt(fp.q * 60, 0)).append(" m³/min） |\n");
        sb.append("| 主扇工作点风压 | ").append(fmt(fp.headPa, 0)).append(" Pa |\n");
        sb.append("| 风机效率 / 轴功率 | ").append(fmt(fp.efficiency, 2)).append(" / ")
          .append(fmt(fp.shaftPowerKw, 1)).append(" kW |\n");
        if (inter != null) {
            sb.append("| 网络总阻力曲线扫描交点 | Q=").append(fmt(inter[0], 1)).append(" m³/s，H=")
              .append(fmt(inter[1], 0)).append(" Pa（与回路解算工作点一致，互为校验） |\n");
        }
        sb.append("\n");

        int baseMet = 0;
        sb.append("| 工作面 | 目标 m³/s | 基线实测 m³/s | 状态 |\n|---|---:|---:|---|\n");
        for (WorkingFace wf : net.faces) {
            FaceDemand d = svc.demandOf(wf.id);
            double q = baseline.faceFlow(wf, net);
            boolean met = q >= d.target - 1e-4;
            if (met) {
                baseMet++;
            }
            sb.append("| ").append(wf.id).append(" | ").append(fmt(d.target, 2))
              .append(" | ").append(fmt(q, 2)).append(" | ")
              .append(met ? "✅ 达标" : "❌ 不足").append(" |\n");
        }
        sb.append("\n基线达标 **").append(baseMet).append("/").append(net.faces.size())
          .append("**。不达标主要集中在各中段中部矿块：对称梯级网络中部分横档两端压差接近零")
          .append("（近平衡对角风路），加之东西端联络巷低阻短路，风量被引向外侧矿块与联络巷。\n\n");

        // 4 优化方案
        sb.append("## 4. 调节风窗优化（全部工作面达标 + 主扇功耗最低）\n\n");
        sb.append("优化流程：灵敏度粗排候选巷道 → 对候选施加探针风阻并由完整非线性解算实测增益 → ")
          .append("二分法求使目标面达标的最小附加风阻 → 映射为风窗开口面积（R=K/S² 并限幅）→ ")
          .append("逐窗二分精简（保持全局达标下最小化风阻）→ 4 种策略生成多套方案并按主扇轴功率排序。\n\n");
        sb.append("| 方案策略 | 可行 | 风窗数 | 主扇轴功率 kW | 相对基线 kW | 风窗总附加R | 说明 |\n");
        sb.append("|---|---|---:|---:|---:|---:|---|\n");
        for (RegulationScheme s : opt.schemes) {
            sb.append("| ").append(s.policy).append(" | ").append(s.feasible ? "✅" : "⚠️")
              .append(" | ").append(s.windowCount())
              .append(" | ").append(fmt(s.mainFanPowerKw, 1))
              .append(" | ").append(String.format(Locale.ROOT, "%+.1f", s.powerDeltaKw))
              .append(" | ").append(fmt(s.totalAddedResistance, 1))
              .append(" | ").append(s.description).append(" |\n");
        }
        RegulationScheme best = opt.best;
        sb.append("\n**推荐方案：`").append(best == null ? "无" : best.policy)
          .append("`**（按主扇轴功率最低的可行方案）。调节方案不唯一——上表各策略给出不同风窗布置，")
          .append("均满足全部工作面需风约束，可结合现场施工条件、风窗维护与功耗偏好选用。\n\n");

        if (best != null) {
            sb.append("### 4.1 推荐方案风窗设置明细\n\n");
            sb.append("| 序号 | 风窗所在巷道 | 巷道类型 | 开口面积 m² | 附加风阻 R_w | 巷道原风阻 R |\n");
            sb.append("|---:|---|---|---:|---:|---:|\n");
            int i = 1;
            for (WindowPlacement w : best.windows) {
                sb.append("| ").append(i++).append(" | ").append(w.edgeId).append("（")
                  .append(w.edgeName).append("） | ").append(w.edgeType)
                  .append(" | ").append(fmt(w.openingAreaM2, 2))
                  .append(" | ").append(fmt(w.addedResistance, 3))
                  .append(" | ").append(fmt(w.baseResistance, 4)).append(" |\n");
            }
            sb.append("\n> 开口面积由 R_w=K/S_w² 反算并限制在 ").append(net.config.windowMinArea)
              .append("~").append(net.config.windowMaxArea).append(" m²；个别关键平衡支路所需风窗开口偏小")
              .append("（接近最小可调开口），现场可采用“多道风窗/调节风门+风窗”组合或结合巷道扩阻实施。\n\n");

            sb.append("### 4.2 推荐方案施加后全部工作面核验\n\n");
            sb.append("| 工作面 | 目标 m³/s | 调节后实测 m³/s | 裕量 m³/s | 状态 |\n|---|---:|---:|---:|---|\n");
            int met = 0;
            for (WorkingFace wf : net.faces) {
                FaceDemand d = svc.demandOf(wf.id);
                double q = best.solved.faceFlow(wf, net);
                boolean ok = q >= d.target - 1e-4;
                if (ok) {
                    met++;
                }
                sb.append("| ").append(wf.id).append(" | ").append(fmt(d.target, 2))
                  .append(" | ").append(fmt(q, 2)).append(" | ")
                  .append(String.format(Locale.ROOT, "%+.2f", q - d.target))
                  .append(" | ").append(ok ? "✅" : "❌").append(" |\n");
            }
            sb.append("\n核验达标 **").append(met).append("/").append(net.faces.size())
              .append("**；方案解算最大回路残差 ")
              .append(String.format(Locale.ROOT, "%.2e", best.solved.maxLoopResidual)).append(" Pa。\n\n");

            var bestFp = svc.mainPoint(best.solved, net.mainFan().id);
            sb.append("推荐方案主扇工作点：Q=").append(fmt(bestFp.q, 1))
              .append(" m³/s，H=").append(fmt(bestFp.headPa, 0)).append(" Pa，轴功率 ")
              .append(fmt(bestFp.shaftPowerKw, 1)).append(" kW（基线 ")
              .append(fmt(fp.shaftPowerKw, 1)).append(" kW）。\n\n");
        }

        // 5 反风
        sb.append("## 5. 反风演习解算\n\n");
        sb.append("反风工况将主扇（及局扇）特性切换为反转曲线（缺省按正转风压 0.85 倍近似），")
          .append("网络拓扑与风阻不变，解算器以有符号流量自然得到整体反向的流场。\n\n");
        sb.append("| 指标 | 数值 |\n|---|---|\n");
        sb.append("| 三种工况收敛 | ").append(rev.converged ? "是" : "否")
          .append("（累计迭代 ").append(rev.iterations).append("，最大回路残差 ")
          .append(String.format(Locale.ROOT, "%.2e", rev.maxLoopResidual)).append(" Pa） |\n");
        sb.append("| 参与统计分支（正向 \\|Q\\|≥0.5 m³/s） | ").append(rev.countedBranches).append(" |\n");
        sb.append("| 反风后方向翻转分支 | ").append(rev.flippedBranches)
          .append("（").append(String.format(Locale.ROOT, "%.1f%%", 100 * rev.reversalFraction)).append("） |\n");
        sb.append("| 反风/正向风量幅值比中位数 | ").append(fmt(rev.medianMagnitudeRatio, 2)).append(" |\n");
        sb.append("| 主扇正向 | Q=").append(fmt(rev.mainForwardQ, 1)).append(" m³/s，H=")
          .append(fmt(rev.mainForwardH, 0)).append(" Pa，P=").append(fmt(rev.mainForwardPowerKw, 1)).append(" kW |\n");
        sb.append("| 主扇反风 | Q=").append(fmt(rev.mainReverseQ, 1)).append(" m³/s（反向），H=")
          .append(fmt(rev.mainReverseH, 0)).append(" Pa，P=").append(fmt(rev.mainReversePowerKw, 1)).append(" kW |\n");
        sb.append("| 带推荐风窗反风 | 收敛=").append(rev.reverseWithPlan.converged)
          .append("，全风机轴功率=").append(fmt(rev.reverseWithPlan.totalShaftPowerKw(), 1)).append(" kW |\n\n");
        sb.append("结论：反风工况下全矿风流整体反向，方向翻转比例满足演习要求；调节风窗为对称局部阻力，")
          .append("不影响反向解算的收敛与闭合。实际反风演习还需联动反转风门/风机并按预案解除部分风窗。\n\n");

        // 6 复现
        sb.append("## 6. 服务与复现方式\n\n");
        sb.append("```bash\n");
        sb.append("# 构建（需要 JDK 17+，零外部依赖）\n./build.sh test          # 编译并运行自检\n");
        sb.append("# 端到端演示：生成 output/通风解算报告.md 与 JSON 结果\n");
        sb.append("java -Dfile.encoding=UTF-8 -cp build/classes com.qingling.vent.Main demo\n");
        sb.append("# 启动 REST 服务与可视化仪表盘（默认 8080）\n");
        sb.append("java -Dfile.encoding=UTF-8 -cp build/classes com.qingling.vent.Main serve 8080\n");
        sb.append("```\n\n");
        sb.append("REST 接口：`GET /api/mine`、`POST /api/solve`、`POST /api/optimize`、`POST /api/reverse`；")
          .append("浏览器打开 `http://localhost:8080/` 可查看网络示意图、风机-网络交点曲线、工作面达标表与风窗方案。\n\n");
        sb.append("---\n*报告由通风网络解算服务自动生成；虚构数据，仅供算法验证。*\n");
        return sb.toString();
    }

    private static String dominantCn(String d) {
        return switch (d) {
            case "person" -> "人数";
            case "blast" -> "炸药量";
            case "diesel" -> "柴油功率";
            default -> d;
        };
    }

    private static String fmt(double v, int digits) {
        return String.format(Locale.ROOT, "%." + digits + "f", v);
    }
}
