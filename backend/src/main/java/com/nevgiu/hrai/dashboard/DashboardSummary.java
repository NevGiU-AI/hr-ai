package com.nevgiu.hrai.dashboard;

public record DashboardSummary(long approvedJobs, long candidateRecords,
                               long candidatesWithCurrentEvaluation, long currentCandidateJobPairs) {}
