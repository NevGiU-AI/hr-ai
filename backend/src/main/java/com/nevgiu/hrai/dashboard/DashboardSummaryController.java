package com.nevgiu.hrai.dashboard;

import com.nevgiu.hrai.security.AppUserPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DashboardSummaryController {
    private final DashboardSummaryQuery query;

    public DashboardSummaryController(DashboardSummaryQuery query) {
        this.query = query;
    }

    @GetMapping("/api/dashboard/summary")
    public ResponseEntity<DashboardSummary> summary(@AuthenticationPrincipal AppUserPrincipal actor,
                                                    @RequestParam(required = false) Long jobId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(query.read(actor.organizationId(), jobId));
    }
}
