package com.nevgiu.hrai.job;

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

import com.nevgiu.hrai.job.dto.ApproveJobRequest;
import com.nevgiu.hrai.job.dto.JobGenerationRequest;
import com.nevgiu.hrai.job.dto.JobGenerationResponse;
import com.nevgiu.hrai.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/jobs")
@Tag(name = "Jobs")
@SecurityRequirement(name = "sessionCookie")
public class JobController {

    private final JobGenerationService jobGenerationService;
    private final JobRepository jobRepository;

    public JobController(JobGenerationService jobGenerationService, JobRepository jobRepository) {
        this.jobGenerationService = jobGenerationService;
        this.jobRepository = jobRepository;
    }

    @PostMapping("/generate")
    @Operation(summary = "Generate a draft", description = "ADMIN or RECRUITER. Does not persist an approved job.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "502", description = "Job generation unavailable or invalid provider response",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public JobGenerationResponse generate(@RequestBody JobGenerationRequest request) {
        return jobGenerationService.generateJobOffer(request);
    }

    @PostMapping("/approve")
    @Operation(summary = "Approve a reviewed offer", description = "ADMIN or RECRUITER. Saves the submitted final offer in the signed-in organization.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public Job approve(@RequestBody ApproveJobRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return jobGenerationService.approveJob(request, principal.organizationId());
    }

    @GetMapping
    @Operation(summary = "List approved jobs", description = "Returns jobs in the signed-in organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public Iterable<Job> findAll(@AuthenticationPrincipal AppUserPrincipal principal) {
        return jobRepository.findAllByOrganizationId(principal.organizationId());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read an approved job", description = "Looks up the job within the signed-in organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public Job findById(@PathVariable Long id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return jobRepository.findByIdAndOrganizationId(id, principal.organizationId()).orElseThrow();
    }
}
