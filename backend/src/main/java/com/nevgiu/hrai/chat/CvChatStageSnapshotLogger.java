package com.nevgiu.hrai.chat;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.observation.DefaultEmbeddingModelObservationConvention;
import org.springframework.ai.observation.conventions.AiOperationType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** Emits aggregate timer counters to backend logs only during an explicitly enabled benchmark. */
@Component
@ConditionalOnProperty(name = "app.cv-chat.stage-snapshots-enabled", havingValue = "true")
class CvChatStageSnapshotLogger {
    private static final Logger LOGGER = LoggerFactory.getLogger(CvChatStageSnapshotLogger.class);
    private final MeterRegistry registry;

    CvChatStageSnapshotLogger(MeterRegistry registry) {
        this.registry = registry;
    }

    @Scheduled(initialDelay = 30, fixedDelay = 30, timeUnit = TimeUnit.SECONDS)
    void logSnapshot() {
        // Look up only the reviewed stage/outcome combinations. Do not iterate over arbitrary tag values
        // or include exception details, request data, or registry-wide metadata in the report.
        for (var stage : CvChatStageTimers.Stage.values()) {
            for (String outcome : new String[]{"completed", "failed"}) {
                var timer = registry.find(CvChatStageTimers.METRIC).tags("stage", stage.label(), "outcome", outcome)
                        .timer();
                if (timer == null) continue;
                var snapshot = timer.takeSnapshot();
                LOGGER.info("CV_CHAT_STAGE_SNAPSHOT stage={} outcome={} count={} totalMs={}",
                        stage.label(), outcome, snapshot.count(), snapshot.total(TimeUnit.MILLISECONDS));
            }
        }
        logEmbeddingSnapshot();
    }

    private void logEmbeddingSnapshot() {
        long count = 0;
        double totalMs = 0;
        // Spring AI uses the same metric name for chat and embedding. Select only embedding timers and
        // aggregate across series without emitting model, provider, or error tags.
        var timers = registry.find(DefaultEmbeddingModelObservationConvention.DEFAULT_NAME)
                .tag("gen_ai.operation.name", AiOperationType.EMBEDDING.value()).timers();
        for (var timer : timers) {
            var snapshot = timer.takeSnapshot();
            count += snapshot.count();
            totalMs += snapshot.total(TimeUnit.MILLISECONDS);
        }
        LOGGER.info("CV_CHAT_EMBEDDING_SNAPSHOT count={} totalMs={}", count, totalMs);
    }
}
