package com.nevgiu.hrai.dashboard;

import java.util.List;

public record DashboardCoveragePage(long total, int page, int size, List<Entry> items) {
    public record Entry(long candidateId, String candidateName) {}
}
