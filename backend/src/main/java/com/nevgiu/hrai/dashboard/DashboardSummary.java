package com.nevgiu.hrai.dashboard;

import io.swagger.v3.oas.annotations.media.Schema;

public record DashboardSummary(
        @Schema(description = "Approved jobs in the organization, regardless of filter.") long approvedJobs,
        @Schema(description = "Candidate records in the organization, regardless of filter.") long candidateRecords,
        @Schema(description = "Distinct candidates with a non-invalidated evaluation in scope.")
        long candidatesWithCurrentEvaluation,
        @Schema(description = "Distinct candidate–job pairs with a non-invalidated evaluation in scope.")
        long currentCandidateJobPairs) {}
