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

import com.nevgiu.hrai.security.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/cv-documents")
@Tag(name = "CV documents")
@SecurityRequirement(name = "sessionCookie")
public class CvOriginalController {
    private final CvOriginalService originals;
    private final CvLegalHoldService legalHolds;
    private final CvRetentionService retention;
    private final CvDocumentReprocessingService reprocessing;

    public CvOriginalController(CvOriginalService originals, CvLegalHoldService legalHolds,
                                CvRetentionService retention, CvDocumentReprocessingService reprocessing) {
        this.originals = originals;
        this.legalHolds = legalHolds;
        this.retention = retention;
        this.reprocessing = reprocessing;
    }

    @GetMapping("/{documentId}/original")
    @Operation(summary = "Download the original PDF", description = "ADMIN or RECRUITER. Returns a PDF attachment with Cache-Control: no-store.")
    @ApiResponse(responseCode = "200", description = "PDF attachment",
            content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<byte[]> download(@PathVariable Long documentId,
                                           @AuthenticationPrincipal AppUserPrincipal actor) {
        CvOriginalDownload download = originals.download(documentId, actor);
        return ResponseEntity.ok()
                // Originals contain personal data and must not remain in shared browser or intermediary caches.
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.filename(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(download.contentType()))
                .contentLength(download.contentLength())
                .body(download.content());
    }

    @DeleteMapping("/{documentId}/original")
    @Operation(summary = "Delete the original PDF only", description = "ADMIN only. Preserves candidate data, extracted text and evaluations.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Completed", content = @Content)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Legal hold or incompatible document state",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> delete(@PathVariable Long documentId,
                                       @AuthenticationPrincipal AppUserPrincipal actor) {
        originals.delete(documentId, actor);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{documentId}/legal-hold")
    @Operation(summary = "Set or release legal hold", description = "ADMIN only. Releasing a hold can immediately expire an original past its retention deadline.",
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
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> updateLegalHold(@PathVariable Long documentId,
                                                @Valid @RequestBody UpdateLegalHoldRequest request,
                                                @AuthenticationPrincipal AppUserPrincipal actor) {
        boolean expiredAfterRelease = legalHolds.update(documentId, request.held(), actor);
        if (expiredAfterRelease) {
            // CvLegalHoldService has committed before this call, allowing the new expiry transaction to see the release.
            retention.expire(documentId);
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{documentId}/reprocess")
    @Operation(summary = "Reprocess the stored CV", description = "ADMIN or RECRUITER. Rescans the original and replaces extraction on success, invalidating current evaluations without deleting their history.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Completed", content = @Content)
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "404", description = "Resource not found in the signed-in organization or unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Legal hold or incompatible document state",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CV failed security or extraction validation",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Required scanning or storage service unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<Void> reprocess(@PathVariable Long documentId,
                                          @AuthenticationPrincipal AppUserPrincipal actor) {
        reprocessing.reprocess(documentId, actor);
        return ResponseEntity.noContent().build();
    }
}
