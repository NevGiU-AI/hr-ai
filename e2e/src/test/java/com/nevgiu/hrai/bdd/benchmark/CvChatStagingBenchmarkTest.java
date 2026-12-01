package com.nevgiu.hrai.bdd.benchmark;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CvChatStagingBenchmarkTest {
    @Test
    void operationalModesUseOneCandidateAndExpectToolStatus() throws Exception {
        for (String mode : List.of("warnings", "evaluation")) {
            assertThat(CvChatStagingBenchmark.candidateIds("123", mode)).containsExactly(123L);
            assertThat(CvChatStagingBenchmark.expectedKind(mode)).isEqualTo("TOOL_STATUS");
            assertThatThrownBy(() -> CvChatStagingBenchmark.candidateIds("123,456", mode))
                    .hasMessageContaining("one positive candidate ID");
        }
    }

    @Test
    void parsesOnlyExplicitWorkloadScopes() throws Exception {
        assertThat(CvChatStagingBenchmark.candidateIds("123,456", "comparison")).containsExactly(123L, 456L);
        assertThat(CvChatStagingBenchmark.candidateIds("-", "discovery")).isEmpty();
        assertThat(CvChatStagingBenchmark.candidateIds("123", "grounded")).containsExactly(123L);
        assertThatThrownBy(() -> CvChatStagingBenchmark.candidateIds("123,123", "comparison"))
                .hasMessageContaining("distinct IDs");
        assertThatThrownBy(() -> CvChatStagingBenchmark.candidateIds("123", "comparison"))
                .hasMessageContaining("2–5");
        assertThatThrownBy(() -> CvChatStagingBenchmark.candidateIds("123", "discovery"))
                .hasMessageContaining("instead of candidate IDs");
    }

    @Test
    void computesNearestRankFromSuccessfulSamples() {
        var samples = List.of(1.0, 2.0, 3.0, 4.0);
        assertThat(CvChatStagingBenchmark.percentile(samples, .50)).isEqualTo(2.0);
        assertThat(CvChatStagingBenchmark.percentile(samples, .99)).isEqualTo(4.0);
        assertThat(CvChatStagingBenchmark.percentile(List.of(), .95)).isNull();
    }

    @Test
    void rejectsMissingConfirmationAndExcessConcurrencyBeforeMakingRequests() {
        assertThatThrownBy(() -> CvChatStagingBenchmark.main(new String[]{"123", "ocr", "2", "2"}))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("--confirm-synthetic-staging");
        assertThatThrownBy(() -> CvChatStagingBenchmark.main(
                new String[]{"123", "ocr", "2", "5", "--confirm-synthetic-staging"}))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("2–4 workers");
    }
}
