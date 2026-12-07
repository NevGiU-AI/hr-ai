package com.nevgiu.hrai.dashboard;

import java.util.List;
import java.time.Instant;

public record DashboardEvaluationPage(long total, int page, int size, List<Entry> items) {
    public record Entry(long candidateId, long jobId, long evaluationId,
                        String candidateName, String jobTitle, Instant evaluatedAt) {}
}
