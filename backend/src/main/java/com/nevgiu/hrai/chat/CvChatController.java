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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat/candidates")
@Tag(name = "CV chat discovery and questions")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
@ApiResponse(responseCode = "403", description = "Requires ADMIN, RECRUITER, or REVIEWER; writes also require a valid CSRF token",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class CvChatController {
    private final CvChatService service;
    private final CvChatCandidateResolutionService candidateResolution;
    private final CvChatComparisonService comparisonService;
    private final CvChatLanguageScopeService languageScopeService;

    public CvChatController(CvChatService service, CvChatCandidateResolutionService candidateResolution,
                            CvChatComparisonService comparisonService,
                            CvChatLanguageScopeService languageScopeService) {
        this.service = service;
        this.candidateResolution = candidateResolution;
        this.comparisonService = comparisonService;
        this.languageScopeService = languageScopeService;
    }

    /**
     * Converts an exact human-readable candidate name into tenant-verified candidate IDs before later retrieval.
     * The authenticated organization is server-owned and never accepted from the request or an AI-generated argument.
     */
    @PostMapping("/resolve")
    @Operation(summary = "Resolve an exact candidate name",
            description = "Returns tenant-scoped matches without retrieving CV evidence.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Candidate or approved job not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatCandidateResolutionResponse resolve(@Valid @RequestBody CvChatCandidateResolutionRequest request,
                                                     @AuthenticationPrincipal AppUserPrincipal actor) {
        return candidateResolution.resolve(request.name(), actor.organizationId());
    }

    /** Returns tenant-scoped partial-name choices; the caller must explicitly select an ID before CV retrieval. */
    @PostMapping("/search")
    @Operation(summary = "Search candidate names",
            description = "Returns partial-name candidate choices; select an ID before asking about the CV.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatCandidateSearchResponse search(@Valid @RequestBody CvChatCandidateSearchRequest request,
                                                @AuthenticationPrincipal AppUserPrincipal actor) {
        return candidateResolution.search(request.query(), actor.organizationId());
    }

    /** Proposes tenant-scoped candidate cards from natural language; no CV evidence is accessed before confirmation. */
    @PostMapping("/scope")
    @Operation(summary = "Propose candidate scope",
            description = "Uses natural language to propose candidate cards, not to confirm scope or read CV evidence.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatLanguageScopeResponse proposeScope(@Valid @RequestBody CvChatLanguageScopeRequest request,
                                                    @AuthenticationPrincipal AppUserPrincipal actor) {
        return languageScopeService.propose(request.message(), actor.organizationId());
    }

    /** Compares only the explicit candidate IDs after the service verifies every ID in the authenticated tenant. */
    @PostMapping("/compare")
    @Operation(summary = "Compare confirmed candidates",
            description = "Requires two to five distinct tenant-visible candidate IDs and optionally one approved job.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Candidate or approved job not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CV evidence unavailable for the selected scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatComparisonResponse compare(@Valid @RequestBody CvChatComparisonRequest request,
                                            @AuthenticationPrincipal AppUserPrincipal actor) {
        return comparisonService.compare(
                request.candidateIds(), request.message(), request.jobId(), actor.organizationId());
    }

    /**
     * Answers one question about an explicitly selected candidate.
     *
     * <p>The organization is always taken from the authenticated server-side principal. It is intentionally absent
     * from the request body so a caller or the model cannot select a different tenant.</p>
     */
    @PostMapping("/{candidateId}")
    @Operation(summary = "Ask about a selected candidate",
            description = "Answers a single question within the authenticated organization. Does not create a conversation.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Candidate or approved job not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CV evidence unavailable for the selected scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvChatResponse ask(@PathVariable Long candidateId, @Valid @RequestBody CvChatRequest request,
                              @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.ask(candidateId, request.message(), actor.organizationId());
    }
}
