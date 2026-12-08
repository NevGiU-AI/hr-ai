package com.nevgiu.hrai.chat.memory;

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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/chat/conversations")
@Tag(name = "CV chat conversations")
@SecurityRequirement(name = "sessionCookie")
@ApiResponse(responseCode = "401", description = "Authentication required",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
@ApiResponse(responseCode = "403", description = "Requires ADMIN, RECRUITER, or REVIEWER; writes also require a valid CSRF token",
        content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
class CvChatConversationController {
    private final CvChatConversationService service;
    private final CvChatConversationTurnService turns;

    CvChatConversationController(CvChatConversationService service, CvChatConversationTurnService turns) {
        this.service = service;
        this.turns = turns;
    }

    @PostMapping
    @Operation(summary = "Create a conversation",
            description = "Confirm one to five distinct candidate IDs and optionally one approved job ID. The server derives owner and organization from the session.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "201", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.CREATED)
    CvChatConversationResponse create(@Valid @RequestBody CvChatConversationRequests.Create request,
                                      @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.create(request, actor);
    }

    @GetMapping
    @Operation(summary = "List active conversations",
            description = "Lists active conversations owned by the signed-in user.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    List<CvChatConversationResponse> list(@AuthenticationPrincipal AppUserPrincipal actor) {
        return service.list(actor);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read a conversation",
            description = "Returns the active conversation only to its owner in the same organization.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    CvChatConversationResponse get(@PathVariable String id,
                                   @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.get(id, actor);
    }

    @GetMapping("/{id}/messages")
    @Operation(summary = "Read conversation history",
            description = "Returns the visible timeline, not internal model memory.")
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    CvChatConversationHistoryResponse history(@PathVariable String id,
                                               @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.history(id, actor);
    }

    @PutMapping("/{id}/scope")
    @Operation(summary = "Replace confirmed scope",
            description = "Submit the complete candidate and optional job scope with the current version. Reload on conflict rather than overwriting another update.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Conversation changed; reload and retry",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    CvChatConversationResponse replaceScope(@PathVariable String id,
                                            @Valid @RequestBody CvChatConversationRequests.ReplaceScope request,
                                            @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.replaceScope(id, request, actor);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a conversation",
            description = "Permanently deletes the owned conversation and its history.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "204", description = "Conversation deleted", content = @Content)
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id, @AuthenticationPrincipal AppUserPrincipal actor) {
        service.delete(id, actor);
    }

    /** Executes one grounded follow-up against only the conversation's persisted, reauthorized visible scope. */
    @PostMapping("/{id}/messages")
    @Operation(summary = "Send a follow-up",
            description = "Sends only the question text. The server reauthorizes the stored candidate and job scope. An answer kind is a successful workflow outcome, not an HTTP error.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true))
    @ApiResponse(responseCode = "200", description = "Successful response", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid request or scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "Conversation or scoped resource not found",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Conversation changed; reload and retry",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "422", description = "CV evidence unavailable for the selected scope",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Required chat provider or retrieval service failed",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    CvChatConversationTurnResponse ask(@PathVariable String id,
                                       @Valid @RequestBody CvChatConversationRequests.FollowUp request,
                                       @AuthenticationPrincipal AppUserPrincipal actor) {
        return turns.ask(id, request.message(), actor);
    }
}
