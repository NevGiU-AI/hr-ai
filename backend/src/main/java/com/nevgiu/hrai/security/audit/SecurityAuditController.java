package com.nevgiu.hrai.security.audit;

import com.nevgiu.hrai.web.SecurityError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import com.nevgiu.hrai.security.AppUserPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/security-events")
@Tag(name = "Security audit", description = "Requires ADMIN in the signed-in organization.")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
@ApiResponse(responseCode = "403", description = "Administrator role required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class SecurityAuditController {
    private final SecurityAuditService audit;

    public SecurityAuditController(SecurityAuditService audit) {
        this.audit = audit;
    }

    @GetMapping
    @Operation(summary = "List security events",
            description = "Lists events for the signed-in administrator's organization, newest first. Page is zero-based; negative pages become 0, and size is clamped between 1 and 100. No other query filters are supported.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed pagination parameter")
    public SecurityAuditPageResponse findAll(@AuthenticationPrincipal AppUserPrincipal principal,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "50") int size) {
        return audit.findAll(principal.organizationId(), page, size);
    }
}
