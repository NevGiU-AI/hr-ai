package com.nevgiu.hrai.chat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.observation.DefaultEmbeddingModelObservationConvention;
import org.springframework.ai.observation.conventions.AiOperationType;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class CvChatStageSnapshotLoggerTest {
    @Test
    void logsOnlyReviewedCountersIncludingZeroCount() {
        var registry = new SimpleMeterRegistry();
        try {
            new CvChatStageTimers(registry);
            registry.get(CvChatStageTimers.METRIC).tags("stage", "generation", "outcome", "completed")
                    .timer().record(Duration.ofMillis(120));
            registry.timer(CvChatStageTimers.METRIC, "stage", "unreviewed", "outcome", "completed")
                    .record(Duration.ofMillis(50));
            String operation = DefaultEmbeddingModelObservationConvention.DEFAULT_NAME;
            registry.timer(operation, "gen_ai.operation.name", AiOperationType.EMBEDDING.value(), "model", "fixture-a")
                    .record(Duration.ofMillis(30));
            registry.timer(operation, "gen_ai.operation.name", AiOperationType.EMBEDDING.value(), "model", "fixture-b")
                    .record(Duration.ofMillis(20));
            registry.timer(operation, "gen_ai.operation.name", "chat", "model", "fixture-chat")
                    .record(Duration.ofMillis(999));
            var logger = (Logger) LoggerFactory.getLogger(CvChatStageSnapshotLogger.class);
            var appender = new ListAppender<ILoggingEvent>();
            appender.start();
            logger.addAppender(appender);
            try {
                new CvChatStageSnapshotLogger(registry).logSnapshot();
                assertThat(appender.list).hasSize(CvChatStageTimers.Stage.values().length * 2 + 1)
                        .extracting(ILoggingEvent::getFormattedMessage)
                        .contains("CV_CHAT_STAGE_SNAPSHOT stage=generation outcome=completed count=1 totalMs=120.0",
                                "CV_CHAT_STAGE_SNAPSHOT stage=generation outcome=failed count=0 totalMs=0.0",
                                "CV_CHAT_EMBEDDING_SNAPSHOT count=2 totalMs=50.0")
                        .noneMatch(line -> line.contains("unreviewed") || line.contains("fixture-"));
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        } finally {
            registry.close();
        }
    }
}
