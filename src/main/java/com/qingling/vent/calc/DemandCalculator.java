package com.qingling.vent.calc;

import com.qingling.vent.model.DemandConfig;
import com.qingling.vent.model.FaceDemand;
import com.qingling.vent.model.WorkingFace;

/**
 * 工作面需风量计算：分别按人数、一次炸药量（排烟时间）、柴油设备功率计算，取最大值。
 *
 * <pre>
 *   Q_人   = 4.0 m³/(min·人) × N 人            （金属非金属矿山安全规程常用下限）
 *   Q_炸药 = K_爆 × A(kg) / t(min)             （炮烟排出经验式，K_爆≈25 m³/kg 量级）
 *   Q_柴油 = k_柴 × P(kW)                      （柴油无轨设备配风，k_柴≈3.6 m³/(min·kW)）
 *   Q_需   = max(Q_人, Q_炸药, Q_柴油) / 60     （换算 m³/s）
 *   Q_目标 = Q_需 × safetyFactor
 * </pre>
 *
 * 系数全部来自 {@link DemandConfig}，可按具体矿山的设计规程覆盖。
 */
public final class DemandCalculator {

    private DemandCalculator() {
    }

    public static FaceDemand compute(WorkingFace face, DemandConfig cfg) {
        double qPersonMin = cfg.personM3MinPerPerson * face.workers;
        double qBlastMin = cfg.blastCoeff * face.blastKg / face.blastVentMinutes;
        double qDieselMin = cfg.dieselM3MinPerKw * face.dieselKw;

        double qPerson = qPersonMin / 60.0;
        double qBlast = qBlastMin / 60.0;
        double qDiesel = qDieselMin / 60.0;

        double requiredMin = Math.max(qPersonMin, Math.max(qBlastMin, qDieselMin));
        String dominant;
        if (requiredMin == qPersonMin) {
            dominant = "person";
        } else if (requiredMin == qBlastMin) {
            dominant = "blast";
        } else {
            dominant = "diesel";
        }

        double required = requiredMin / 60.0;
        double target = required * cfg.safetyFactor;
        return new FaceDemand(face.id, face.name, face.kind,
                qPerson, qBlast, qDiesel, required, target, dominant);
    }
}
