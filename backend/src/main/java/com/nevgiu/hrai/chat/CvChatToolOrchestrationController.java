package com.nevgiu.hrai.chat;

import com.nevgiu.hrai.web.ApiError;
import com.nevgiu.hrai.web.SecurityError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import com.nevgiu.hrai.security.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviewed HTTP boundary for the internal read-tool orchestrator.
 *
 * <p>The response contains an application-validated workflow kind and presentation text. Successful discovery also
 * carries the minimal tenant-authorized cards returned by the exact searches that produced that decision. Those cards
 * are application data, never model output. The organization always comes from the authenticated session.</p>
 */
@RestController
@RequestMapping("/api/chat/tools")
@Tag(name = "CV chat discovery and questions")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
@ApiResponse(responseCode = "403", description = "Requires ADMIN, RECRUITER, or REVIEWER; writes also require a valid CSRF token",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class CvChatToolOrchestrationController {
    private final CvChatToolOrchestrationService orchestration;

    public CvChatToolOrchestrationController(CvChatToolOrchestrationService orchestration) {
        this.orchestration = orchestration;
    }

    /** Candidate discovery can register only the bounded tenant-scoped search callback. */
    @PostMapping("/discover")
    @Operation(summary = "Propose candidates",
            description = "Returns an application-validated discovery outcome and any matching candidate cards. Confirm candidates before retrieving CV evidence.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatToolDiscoveryResponse discover(@Valid @RequestBody CvChatToolDiscoveryRequest request) {
        return orchestration.discover(request.message());
    }

    /** Searches indexed professional evidence across the authenticated organization and returns confirmation cards. */
    @PostMapping("/organization-discover")
    @Operation(summary = "Discover by professional evidence",
            description = "Searches indexed professional evidence within the authenticated organization and returns confirmation cards.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatOrganizationDiscoveryResponse discoverOrganization(
            @Valid @RequestBody CvChatOrganizationDiscoveryRequest request) {
        return orchestration.discoverOrganization(request.message());
    }

    /**
     * Planning begins only after the UI explicitly confirms candidate IDs and, optionally, one approved job ID.
     */
    @PostMapping("/confirmed-scope")
    @Operation(summary = "Plan within confirmed scope",
            description = "Plans for explicitly confirmed candidate IDs and an optional approved job only.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Candidate or approved job not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatToolOrchestrationOutcome confirmedScope(
            @Valid @RequestBody CvChatToolConfirmedScopeRequest request,
            @AuthenticationPrincipal AppUserPrincipal actor) {
        return orchestration.planConfirmedScope(
                request.message(), request.candidateIds(), request.jobId(), actor.organizationId());
    }
}
