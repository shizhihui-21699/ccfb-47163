package com.qingling.vent.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 调节优化总结果：无调节基线 + 若干套可行方案（按主扇功耗升序），
 * {@link #best} 为推荐方案。
 */
public final class OptimizationResult {

    public SolveResult baseline;
    public List<FaceDemand> demands = new ArrayList<>();
    public final List<RegulationScheme> schemes = new ArrayList<>();
    public RegulationScheme best;
    public long elapsedMs;
    public String note;

    public RegulationScheme bestOrNull() {
        return best;
    }
}
