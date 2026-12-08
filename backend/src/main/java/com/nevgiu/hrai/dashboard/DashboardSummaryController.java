package com.nevgiu.hrai.dashboard;

import com.nevgiu.hrai.web.SecurityError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.headers.Header;

import com.nevgiu.hrai.security.AppUserPrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Tag(name = "Dashboard", description = "Organization-scoped reads for ADMIN, RECRUITER, or REVIEWER.")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class DashboardSummaryController {
    private final DashboardSummaryQuery query;

    public DashboardSummaryController(DashboardSummaryQuery query) {
        this.query = query;
    }

    @GetMapping("/api/dashboard/job-activity")
    @Operation(summary = "Compare current evaluation activity across approved jobs",
            description = "Returns up to ten jobs ranked by distinct candidates with a current evaluation, "
                    + "breaking ties by job ID. These counts do not represent applications or conversion rates.")
    @ApiResponse(responseCode = "200", description = "Organization-scoped job activity", useReturnTypeSchema = true,
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public ResponseEntity<List<DashboardJobActivity>> jobActivity(@AuthenticationPrincipal AppUserPrincipal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(query.jobActivity(actor.organizationId()));
    }

    @GetMapping("/api/dashboard/unevaluated-candidates")
    @Operation(summary = "List the evaluation coverage gap",
            description = "Requires a positive approved job ID. Lists organization candidates without a current evaluation for that job, not applicants. Page defaults to 0; size defaults to 25 (allowed: 1–100).")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true,
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid or missing request input")
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Job not found in the signed-in organization")
    public ResponseEntity<DashboardCoveragePage> unevaluatedCandidates(
            @AuthenticationPrincipal AppUserPrincipal actor, @RequestParam long jobId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(query.unevaluatedCandidates(actor.organizationId(), jobId, page, size));
    }

    @GetMapping("/api/dashboard/summary")
    @Operation(summary = "Read dashboard counts",
            description = "Optional positive job ID scopes evaluation counts only. Approved jobs and candidate records remain organization-wide.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true,
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid or missing request input")
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Job not found in the signed-in organization")
    public ResponseEntity<DashboardSummary> summary(@AuthenticationPrincipal AppUserPrincipal actor,
                                                    @RequestParam(required = false) Long jobId) {
        // Counts change over time and the same URL can return different results for different tenants.
        // no-store tells HTTP caches not to keep the response; no-cache would allow storage and require revalidation.
        // This is a cache policy, not an authorization check. The query scopes results to the authenticated tenant.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(query.read(actor.organizationId(), jobId));
    }

    @GetMapping("/api/dashboard/evaluations")
    @Operation(summary = "List current evaluation groups",
            description = "PAIR (default) groups by candidate and job; CANDIDATE groups by candidate. Each group shows its newest current evaluation. Optional positive job ID scopes results. Page defaults to 0; size defaults to 25 (allowed: 1–100).")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true,
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid or missing request input")
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Job not found in the signed-in organization")
    public ResponseEntity<DashboardEvaluationPage> evaluations(
            @AuthenticationPrincipal AppUserPrincipal actor,
            @RequestParam(required = false) Long jobId,
            @RequestParam(defaultValue = "PAIR") DashboardSummaryQuery.GroupBy groupBy,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(query.evaluations(actor.organizationId(), jobId, groupBy, page, size));
    }
}
