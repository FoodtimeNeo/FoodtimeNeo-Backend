package com.FoodtimeNeo.notice;

import com.FoodtimeNeo.config.properties.NoticeRolloutProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ServerPerformanceSamplerTest {

    @Test
    void adaptsBatchSizeAndIntervalToCpuAndMemoryLoad() {
        NoticeRolloutProperties props = new NoticeRolloutProperties(
                true, 5, 30, 100, 200L, 1000L, 5000L, 0.45, 0.75, 0.60, 0.80);

        var low = new ServerPerformanceSampler(props,
                conns -> new ServerPerformanceSampler.Metrics(0.15, 0.30, conns, "LOW"));
        var lowPlan = low.plan(10, null, null);
        assertThat(lowPlan.metrics().loadLevel()).isEqualTo("LOW");
        assertThat(lowPlan.batchSize()).isEqualTo(100);
        assertThat(lowPlan.intervalMs()).isEqualTo(200L);

        var med = new ServerPerformanceSampler(props,
                conns -> new ServerPerformanceSampler.Metrics(0.55, 0.40, conns, "MEDIUM"));
        var medPlan = med.plan(10, null, null);
        assertThat(medPlan.metrics().loadLevel()).isEqualTo("MEDIUM");
        assertThat(medPlan.batchSize()).isEqualTo(30);
        assertThat(medPlan.intervalMs()).isEqualTo(1000L);

        var high = new ServerPerformanceSampler(props,
                conns -> new ServerPerformanceSampler.Metrics(0.88, 0.85, conns, "HIGH"));
        var highPlan = high.plan(10, null, null);
        assertThat(highPlan.metrics().loadLevel()).isEqualTo("HIGH");
        assertThat(highPlan.batchSize()).isEqualTo(5);
        assertThat(highPlan.intervalMs()).isEqualTo(5000L);
    }

    @Test
    void respectsExplicitOverridesWithSafeBounds() {
        NoticeRolloutProperties props = NoticeRolloutProperties.defaults();
        var high = new ServerPerformanceSampler(props,
                conns -> new ServerPerformanceSampler.Metrics(0.95, 0.90, conns, "HIGH"));
        var plan = high.plan(5, 12, 750);
        assertThat(plan.batchSize()).isEqualTo(12);
        assertThat(plan.intervalMs()).isEqualTo(750L);
        assertThat(plan.metrics().loadLevel()).isEqualTo("HIGH");
    }
}
