package com.nevgiu.hrai.evaluation;

import com.nevgiu.hrai.web.SecurityError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.nevgiu.hrai.web.ApiError;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;

import com.nevgiu.hrai.evaluation.dto.EvaluationRequest;
import com.nevgiu.hrai.evaluation.dto.EvaluationResponse;
import com.nevgiu.hrai.evaluation.dto.EvaluationHistoryItem;
import com.nevgiu.hrai.security.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@RestController
@RequestMapping("/api/evaluations")
@Tag(name = "Evaluations")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class EvaluationController {

    private final CvEvaluationService cvEvaluationService;
    private final EvaluationHistoryService evaluationHistoryService;

    public EvaluationController(CvEvaluationService cvEvaluationService,
                                EvaluationHistoryService evaluationHistoryService) {
        this.cvEvaluationService = cvEvaluationService;
        this.evaluationHistoryService = evaluationHistoryService;
    }

    @GetMapping
    @Operation(summary = "List evaluation history",
            description = "Lists current and invalidated evaluations for a candidate in the signed-in organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid or missing request input")
    @ApiResponse(responseCode = "404", description = "Candidate not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public List<EvaluationHistoryItem> history(@RequestParam Long candidateId,
                                               @AuthenticationPrincipal AppUserPrincipal principal) {
        return evaluationHistoryService.findForCandidate(candidateId, principal.organizationId());
    }

    @PostMapping
    @Operation(summary = "Evaluate a candidate against an approved job",
            description = "ADMIN, RECRUITER, or REVIEWER. Uses the candidate's extracted CV and a job from the signed-in organization. Saves a new history row instead of replacing prior results.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Saved evaluation. Skills, keyword density, confidence and overall fit use 0–100; the other component scores use 0–10.",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid or missing request input")
    @ApiResponse(responseCode = "403", description = "Access denied or invalid CSRF token",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Candidate or job not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "Candidate has no extracted CV text",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Evaluation provider failed or returned invalid results",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public EvaluationResponse evaluate(@Valid @RequestBody EvaluationRequest request,
                                       @AuthenticationPrincipal AppUserPrincipal principal) {
        return cvEvaluationService.evaluateCandidate(request, principal.organizationId());
    }
}
