package com.nevgiu.hrai.security;

import com.nevgiu.hrai.security.dto.ChangePasswordRequest;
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
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/password")
@Tag(name = "Authentication")
public class PasswordManagementController {
    private final PasswordManagementService passwords;

    public PasswordManagementController(PasswordManagementService passwords) { this.passwords = passwords; }

    @PutMapping
    @Operation(summary = "Change your password",
            description = "Revokes your sessions after a successful change. Bootstrap CSRF again before signing back in.",
            security = @SecurityRequirement(name = "sessionCookie"),
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "Token for the current session"))
    @ApiResponse(responseCode = "200", description = "Password changed; empty body", content = @Content)
    @ApiResponse(responseCode = "400", description = "Invalid fields, incorrect current password, or unchanged password",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(oneOf = {SecurityError.class, ApiError.class})))
    @ApiResponse(responseCode = "403", description = "Missing or invalid CSRF token",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    public void change(@AuthenticationPrincipal AppUserPrincipal principal,
                       @Valid @RequestBody ChangePasswordRequest request) {
        passwords.change(principal, request);
    }
}
