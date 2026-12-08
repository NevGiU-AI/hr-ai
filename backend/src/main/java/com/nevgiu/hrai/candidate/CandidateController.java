package com.nevgiu.hrai.candidate;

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

import com.nevgiu.hrai.candidate.ingestion.CvIngestionService;
import com.nevgiu.hrai.candidate.ingestion.dto.CvArchiveImportResult;
import com.nevgiu.hrai.candidate.ingestion.dto.CvImportResult;
import com.nevgiu.hrai.security.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/candidates")
@Tag(name = "Candidates and CV import")
@SecurityRequirement(name = "sessionCookie")
public class CandidateController {

    private final CandidateRepository candidateRepository;
    private final CvIngestionService cvIngestionService;
    private final CandidateErasureService candidateErasureService;
    private final CandidateDetailsService candidateDetailsService;
    private final CandidateCorrectionService candidateCorrectionService;

    public CandidateController(CandidateRepository candidateRepository, CvIngestionService cvIngestionService,
                               CandidateErasureService candidateErasureService,
                               CandidateDetailsService candidateDetailsService,
                               CandidateCorrectionService candidateCorrectionService) {
        this.candidateRepository = candidateRepository;
        this.cvIngestionService = cvIngestionService;
        this.candidateErasureService = candidateErasureService;
        this.candidateDetailsService = candidateDetailsService;
        this.candidateCorrectionService = candidateCorrectionService;
    }

    @GetMapping("/{candidateId}/details")
    @Operation(summary = "Read candidate details", description = "Includes CV document metadata within the signed-in organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CandidateDetailsResponse details(@PathVariable Long candidateId,
                                            @AuthenticationPrincipal AppUserPrincipal principal) {
        return candidateDetailsService.find(candidateId, principal);
    }

    @PutMapping("/{candidateId}/metadata")
    @Operation(summary = "Correct candidate metadata", description = "ADMIN or RECRUITER. Does not replace extracted CV text.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Completed", content = @Content)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> updateMetadata(@PathVariable Long candidateId,
                                               @Valid @RequestBody UpdateCandidateMetadataRequest request,
                                               @AuthenticationPrincipal AppUserPrincipal principal) {
        candidateCorrectionService.update(candidateId, request, principal);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    @Operation(summary = "List candidate records", description = "Returns candidates in the signed-in organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public Iterable<Candidate> findAll(@AuthenticationPrincipal AppUserPrincipal principal) {
        return candidateRepository.findAllByOrganizationIdOrderByCreatedAtDescIdDesc(principal.organizationId());
    }

    @PostMapping
    @Operation(summary = "Create a candidate record", description = "ADMIN or RECRUITER. The server assigns the ID and organization.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public Candidate create(@RequestBody Candidate candidate, @AuthenticationPrincipal AppUserPrincipal principal) {
        candidate.setId(null);
        candidate.setOrganizationId(principal.organizationId());
        return candidateRepository.save(candidate);
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import one PDF", description = "ADMIN or RECRUITER. Send the PDF as the multipart file part. The default part limit is 20 MiB. Check the result status even on HTTP 201; a duplicate does not create another candidate.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "201", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "413", description = "Upload or archive limit exceeded",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "415", description = "Unsupported file format",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CV failed security or extraction validation",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<CvImportResult> importPdf(@RequestPart("file") MultipartFile file,
                                                    @AuthenticationPrincipal AppUserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(cvIngestionService.importPdf(file, principal.organizationId()));
    }

    @PostMapping(value = "/import/archive", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Import PDFs from a ZIP", description = "ADMIN or RECRUITER. Send ZIP as the multipart file part, subject to the same 20 MiB part limit by default. Inspect per-entry results; some entries can fail.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "413", description = "Upload or archive limit exceeded",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "415", description = "Unsupported file format",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvArchiveImportResult importArchive(@RequestPart("file") MultipartFile file,
                                               @AuthenticationPrincipal AppUserPrincipal principal) {
        return cvIngestionService.importArchive(file, principal.organizationId());
    }

    @PostMapping("/import/initial")
    @Operation(summary = "Import the configured archive", description = "ADMIN only and disabled unless configured. This request uploads no file.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(oneOf = {SecurityError.class, ApiError.class})))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public CvArchiveImportResult importInitialArchive(@AuthenticationPrincipal AppUserPrincipal principal) {
        return cvIngestionService.importInitialArchive(principal.organizationId());
    }

    @DeleteMapping("/{candidateId}")
    @Operation(summary = "Erase a candidate", description = "ADMIN only. Requires confirmation. Deletes related records, not just the original PDF.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Completed", content = @Content)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Legal hold or incompatible document state",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> erase(@PathVariable Long candidateId,
                                      @Valid @RequestBody EraseCandidateRequest request,
                                      @AuthenticationPrincipal AppUserPrincipal principal) {
        candidateErasureService.erase(candidateId, principal);
        return ResponseEntity.noContent().build();
    }
}
