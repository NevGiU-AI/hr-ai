package com.nevgiu.hrai.chat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CvChatPrometheusScrapeTest {
    @Test
    void selectedFamilyIncludesTheStageHistogramButNoUnrelatedMetrics() {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            registry.config().meterFilter(new MeterFilter() {
                @Override
                public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                    if (!CvChatStageTimers.METRIC.equals(id.getName())) return config;
                    return DistributionStatisticConfig.builder().percentilesHistogram(true).build().merge(config);
                }
            });
            var stages = new CvChatStageTimers(registry);
            stages.measure(CvChatStageTimers.Stage.GENERATION, () -> "synthetic reply");
            registry.counter("unrelated.metric", "example", "synthetic-label").increment();

            var scrape = registry.scrape("text/plain", Set.of("hr_ai_cv_chat_stage_seconds"));

            assertThat(scrape)
                    .contains("hr_ai_cv_chat_stage_seconds_bucket", "hr_ai_cv_chat_stage_seconds_count",
                            "hr_ai_cv_chat_stage_seconds_sum", "stage=\"generation\"", "outcome=\"completed\"")
                    .doesNotContain("unrelated_metric", "synthetic-label", "synthetic reply");
        } finally {
            registry.close();
        }
    }
}
