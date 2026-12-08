package com.nevgiu.hrai.security;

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

import com.nevgiu.hrai.security.dto.AccountResponse;
import com.nevgiu.hrai.security.dto.CreateAccountRequest;
import com.nevgiu.hrai.security.dto.UpdateAccountRolesRequest;
import com.nevgiu.hrai.security.dto.UpdateAccountStatusRequest;
import com.nevgiu.hrai.security.dto.ResetPasswordRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "Administration", description = "Requires ADMIN in the signed-in organization.")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
@ApiResponse(responseCode = "403", description = "Administrator role required, or CSRF token invalid on writes",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
public class AccountAdministrationController {
    private final AccountAdministrationService accounts;

    public AccountAdministrationController(AccountAdministrationService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    @Operation(summary = "List accounts",
            description = "Lists accounts within the signed-in administrator's organization, ordered by email.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    public List<AccountResponse> findAll(@AuthenticationPrincipal AppUserPrincipal principal) {
        return accounts.findAll(principal.organizationId());
    }

    @PostMapping
    @Operation(summary = "Create an account",
            description = "Creates an account in the signed-in organization. The password is write-only and is never returned.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "201", description = "Account created", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request")
    @ApiResponse(responseCode = "409", description = "Account could not be created with this email",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse create(@Valid @RequestBody CreateAccountRequest request,
                                  @AuthenticationPrincipal AppUserPrincipal principal) {
        return accounts.create(principal.organizationId(), principal.id(), request);
    }

    @PutMapping("/{accountId}/roles")
    @Operation(summary = "Replace account roles",
            description = "Replaces the complete role set and revokes existing sessions. Cannot change your own roles or remove the last enabled administrator.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request")
    @ApiResponse(responseCode = "404", description = "Account not found in the signed-in organization",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Account change conflicts with administration rules",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public AccountResponse updateRoles(@PathVariable Long accountId,
                                       @Valid @RequestBody UpdateAccountRolesRequest request,
                                       @AuthenticationPrincipal AppUserPrincipal principal) {
        return accounts.updateRoles(principal.organizationId(), principal.id(), accountId, request);
    }

    @PutMapping("/{accountId}/status")
    @Operation(summary = "Set account status",
            description = "Disabling revokes existing sessions. Cannot change your own status here or disable the last enabled administrator.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request")
    @ApiResponse(responseCode = "404", description = "Account not found in the signed-in organization",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Account change conflicts with administration rules",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public AccountResponse updateStatus(@PathVariable Long accountId,
                                        @Valid @RequestBody UpdateAccountStatusRequest request,
                                        @AuthenticationPrincipal AppUserPrincipal principal) {
        return accounts.updateStatus(principal.organizationId(), principal.id(), accountId, request);
    }

    @PostMapping("/{accountId}/sessions/revoke")
    @Operation(summary = "Revoke account sessions",
            description = "Revokes sessions indexed for another account and returns the revokedSessions count.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Account not found in the signed-in organization",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Account change conflicts with administration rules",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public java.util.Map<String, Integer> revokeSessions(@PathVariable Long accountId,
                                                         @AuthenticationPrincipal AppUserPrincipal principal) {
        return java.util.Map.of("revokedSessions",
                accounts.revokeSessions(principal.organizationId(), principal.id(), accountId));
    }

    @PostMapping("/{accountId}/lockout/unlock")
    @Operation(summary = "Clear account lockout",
            description = "Clears the login lockout for another account. Does not enable a disabled account.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Account not found in the signed-in organization",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Account change conflicts with administration rules",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    public AccountResponse unlock(@PathVariable Long accountId,
                                  @AuthenticationPrincipal AppUserPrincipal principal) {
        return accounts.unlock(principal.organizationId(), principal.id(), accountId);
    }

    @PutMapping("/{accountId}/password")
    @Operation(summary = "Reset another account's password",
            description = "Sets a new password and revokes the target account's current sessions. Use the self-service password endpoint for your own account.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Password reset; empty body", content = @Content)
    @ApiResponse(responseCode = "400", description = "Invalid request")
    @ApiResponse(responseCode = "404", description = "Account not found in the signed-in organization",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Account change conflicts with administration rules",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@PathVariable Long accountId,
                              @Valid @RequestBody ResetPasswordRequest request,
                              @AuthenticationPrincipal AppUserPrincipal principal) {
        accounts.resetPassword(principal.organizationId(), principal.id(), accountId, request);
    }
}
