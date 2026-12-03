package com.mine.vent;

import com.mine.vent.api.VentHttpServer;
import com.mine.vent.data.SampleMine;
import com.mine.vent.io.MineDataLoader;
import com.mine.vent.model.MineData;
import com.mine.vent.model.SolveResult;
import com.mine.vent.solve.ReversalService;
import com.mine.vent.solve.VentService;
import com.mine.vent.util.Json;

import java.util.Map;

/**
 * 命令行入口。
 *
 * 用法：
 *   java -jar vent-service.jar serve [port]            启动 HTTP 服务（默认 8080）
 *   java -jar vent-service.jar demo                    内置示例矿完整解算
 *   java -jar vent-service.jar solve <mine.json>      对 JSON 文件解算
 *   java -jar vent-service.jar reverse                示例矿反风演习
 *   java -jar vent-service.jar export <out.json>      导出示例矿 JSON
 */
public class Main {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            return;
        }
        switch (args[0]) {
            case "serve" -> {
                int port = args.length > 1 ? Integer.parseInt(args[1])
                        : Integer.parseInt(System.getenv().getOrDefault("VENT_PORT", "8080"));
                VentHttpServer http = new VentHttpServer(port);
                http.start();
                System.out.println("通风网络解算服务已启动: http://0.0.0.0:" + port);
                System.out.println("路由: /health /api/mine/sample /api/solve /api/solve/natural /api/demand /api/reversal");
                Thread.currentThread().join();
            }
            case "demo" -> runDemo();
            case "solve" -> {
                if (args.length < 2) { usage(); return; }
                MineData mine = MineDataLoader.fromJson(java.nio.file.Files.readString(
                        java.nio.file.Paths.get(args[1])));
                SolveResult r = new VentService().solve(mine);
                System.out.println(Json.writePretty(r.toMap()));
            }
            case "reverse" -> runReverse();
            case "export" -> {
                String out = args.length > 1 ? args[1] : "data/mine-sample.json";
                java.nio.file.Files.writeString(java.nio.file.Paths.get(out),
                        MineDataLoader.toJson(SampleMine.create()));
                System.out.println("示例矿数据已导出: " + out);
            }
            default -> usage();
        }
    }

    private static void runDemo() {
        MineData mine = SampleMine.create();
        VentService service = new VentService();
        SolveResult r = service.solve(mine);

        System.out.println("=".repeat(78));
        System.out.println("  " + mine.mineName + "  通风网络解算报告");
        System.out.println("=".repeat(78));
        System.out.printf("网络规模: %d 节点 / %d 巷道, 收敛=%s, 迭代 %d 次, 残差 %.2f Pa%n",
                mine.nodeCount, mine.branches.size(), r.converged, r.iterations, r.finalResidual);

        System.out.println("\n【主扇工作点】");
        for (SolveResult.FanState f : r.fanStates.values()) {
            System.out.printf("  %-22s Q=%6.2f m³/s  H=%7.1f Pa  轴功率=%6.2f kW  在特性曲线上=%s%n",
                    f.name, f.q, f.h, f.shaftPowerKw, f.onCurve);
            System.out.printf("    年运行 %d h 预计耗电 %.1f MWh%n", VentService.ANNUAL_HOURS, f.annualEnergyMwh);
        }

        System.out.println("\n【工作面需风达标情况】");
        System.out.printf("  %-9s %-22s %8s %8s %8s  %s%n",
                "编号", "名称", "需要", "实际", "富余", "控制因素/达标");
        for (SolveResult.FaceState f : r.faceStates.values()) {
            System.out.printf("  %-9s %-22s %7.2f %8.2f %7.2f  %s/%s%n",
                    f.faceId, f.name, f.requiredQ, f.actualQ,
                    f.actualQ - f.requiredQ, f.governing, f.satisfied ? "达标" : "不足");
        }

        System.out.println("\n【调节风窗方案】（最低功耗：仅补足各回路压差）");
        if (r.regulators.isEmpty()) {
            System.out.println("  自然分网即满足全部工作面需风，无需调节");
        }
        for (SolveResult.Regulator reg : r.regulators) {
            System.out.printf("  %-9s %-24s 服务 %-8s 附加风阻=%8.4f  压损=%7.1f Pa  开窗面积=%5.3f m² (断面 %.1f)%n",
                    reg.branchId, reg.name, reg.faceId, reg.rReg,
                    reg.headLossPa, reg.windowArea, reg.roadwayArea);
        }
        System.out.printf("  调节总压损 %.1f Pa, 主扇总功耗 %.2f kW%n",
                r.totalRegulatorLossPa, r.totalFanPowerKw);

        if (!r.alternatives.isEmpty()) {
            System.out.println("\n【等效备选调节位置】（方案不唯一时的其他选择）");
            for (Map.Entry<String, java.util.List<SolveResult.Regulator>> e : r.alternatives.entrySet()) {
                System.out.println("  工作面 " + e.getKey() + " 备选:");
                for (SolveResult.Regulator a : e.getValue()) {
                    System.out.printf("    -> %-9s %-22s 开窗 %.3f m², 压损 %.1f Pa%n",
                            a.branchId, a.name, a.windowArea, a.headLossPa);
                }
            }
        }

        System.out.println("\n【风速超限与告警】");
        if (r.warnings.isEmpty()) System.out.println("  无");
        else r.warnings.forEach(w -> System.out.println("  - " + w));
        System.out.println("=".repeat(78));
    }

    private static void runReverse() {
        MineData normal = SampleMine.create();
        VentService service = new VentService();
        SolveResult nr = service.solve(normal);
        double[] normalQ = new double[normal.branches.size()];
        for (int j = 0; j < normalQ.length; j++) normalQ[j] = normal.branches.get(j).q;

        ReversalService rev = new ReversalService(normal, 0.6);
        MineData reversed = rev.buildReversedData(normal);
        SolveResult rr = service.solve(reversed, false);

        System.out.println("=".repeat(78));
        System.out.println("  反风演习解算（目标反风率 ≥ 60%）");
        System.out.println("=".repeat(78));
        System.out.printf("反风解算收敛=%s, 迭代 %d 次%n", rr.converged, rr.iterations);
        for (SolveResult.FanState f : rr.fanStates.values()) {
            System.out.printf("  主扇反风工作点: Q=%.2f m³/s, H=%.1f Pa, 功率 %.2f kW%n",
                    f.q, f.h, f.shaftPowerKw);
        }
        System.out.printf("%-9s %12s %12s %9s  %s%n", "工作面", "正常风量", "反风风量", "反风率", "结论");
        for (ReversalService.FaceReverseCheck c : rev.checkFaces(normalQ, extract(reversed))) {
            System.out.printf("%-9s %11.2f %12.2f %8.1f%%  %s%n",
                    c.faceId, c.normalQ, c.reverseQ, c.ratio * 100, c.pass ? "合格" : "不合格");
        }
        if (!rr.warnings.isEmpty()) {
            System.out.println("\n告警:");
            rr.warnings.forEach(w -> System.out.println("  - " + w));
        }
    }

    private static double[] extract(MineData m) {
        double[] q = new double[m.branches.size()];
        for (int j = 0; j < q.length; j++) q[j] = m.branches.get(j).q;
        return q;
    }

    private static void usage() {
        System.out.println("""
                金属矿山井下通风网络解算服务
                用法:
                  java -cp classes com.mine.vent.Main serve [port]   启动 HTTP 服务
                  java -cp classes com.mine.vent.Main demo           示例矿完整解算
                  java -cp classes com.mine.vent.Main solve <file>   JSON 文件解算
                  java -cp classes com.mine.vent.Main reverse        示例矿反风演习
                  java -cp classes com.mine.vent.Main export [file]  导出示例矿 JSON""");
    }
}
