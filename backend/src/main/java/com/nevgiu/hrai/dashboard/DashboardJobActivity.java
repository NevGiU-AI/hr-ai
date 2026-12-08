package com.nevgiu.hrai.dashboard;

/** Counts distinct candidates with current evaluations for one approved job, not applicants. */
public record DashboardJobActivity(long jobId, String jobTitle, long evaluatedCandidates) {}
