package com.nevgiu.hrai.chat.memory;

import com.nevgiu.hrai.chat.CvChatAnswerKind;

import com.nevgiu.hrai.chat.CvChatException;
import com.nevgiu.hrai.security.AppUserPrincipal;
import com.nevgiu.hrai.security.audit.SecurityAuditService;
import com.nevgiu.hrai.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CvChatConversationController.class, properties = "APP_OPENAPI_ENABLED=true")
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = {CvChatConversationController.class, ApiExceptionHandler.class})
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class})
class CvChatConversationControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean CvChatConversationService service;
    @MockitoBean CvChatConversationTurnService turns;
    @MockitoBean SecurityAuditService securityAuditService;

    @Test
    void documentsConversationScopeAndLifecycle() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/chat/conversations'].post.responses['201']").exists())
                .andExpect(jsonPath("$.paths['/api/chat/conversations/{id}/scope'].put.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/chat/conversations/{id}'].delete.responses['204'].content").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/chat/conversations/{id}/messages'].post.requestBody.content['application/json']").exists())
                .andExpect(jsonPath("$.components.schemas.CvChatConversationTurnResponse.properties.kind").exists())
                .andExpect(jsonPath("$.components.schemas.FollowUp.properties.candidateIds").doesNotExist());
    }

    @Test
    void createsConversationFromValidatedIdsWithoutAcceptingTenantOrOwnerFields() throws Exception {
        var actor = actor();
        Instant now = Instant.parse("2026-11-11T05:00:00Z");
        when(service.create(any(), any())).thenReturn(new CvChatConversationResponse(
                "00000000-0000-0000-0000-000000000001", 0,
                List.of(new CvChatConversationResponse.CandidateCard(7L, "Ada", "Engineer")),
                null, now, now, now.plusSeconds(3600)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(post("/api/chat/conversations")
                            .contentType("application/json")
                            .content("{\"candidateIds\":[7],\"jobId\":null," +
                                    "\"organizationId\":\"attacker\",\"ownerUserId\":999}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value("00000000-0000-0000-0000-000000000001"))
                    .andExpect(jsonPath("$.candidates[0].id").value(7))
                    .andExpect(jsonPath("$.organizationId").doesNotExist())
                    .andExpect(jsonPath("$.ownerUserId").doesNotExist());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void rejectsMoreThanFiveCandidates() throws Exception {
        mvc.perform(post("/api/chat/conversations")
                        .contentType("application/json")
                        .content("{\"candidateIds\":[1,2,3,4,5,6]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.candidateIds").exists());
    }

    @Test
    void listsOnlyTheAuthenticatedOwnersActiveConversations() throws Exception {
        var actor = actor();
        Instant now = Instant.parse("2026-11-13T05:00:00Z");
        when(service.list(actor)).thenReturn(List.of(new CvChatConversationResponse(
                "conversation-1", 2,
                List.of(new CvChatConversationResponse.CandidateCard(7L, "Ada", "Engineer")),
                null, now, now, now.plusSeconds(3600))));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(get("/api/chat/conversations"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].id").value("conversation-1"))
                    .andExpect(jsonPath("$[0].candidates[0].name").value("Ada"))
                    .andExpect(jsonPath("$[0].organizationId").doesNotExist());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void executesFollowUpWithoutAcceptingCandidateJobOrTenantOverrides() throws Exception {
        var actor = actor();
        Instant expiry = Instant.parse("2026-11-12T05:00:00Z");
        when(turns.ask(any(), any(), any())).thenReturn(new CvChatConversationTurnResponse(
                "conversation-1", 2, com.nevgiu.hrai.chat.CvChatAnswerKind.ANSWER, "Grounded answer [CV-7].",
                List.of(new CvChatConversationResponse.CandidateCard(7L, "Ada", "Engineer")),
                null, List.of(new com.nevgiu.hrai.chat.CvChatResponse.Citation(
                        "CV-7", 7L, 7L, null, "Evidence")), expiry, null));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(post("/api/chat/conversations/conversation-1/messages")
                            .contentType("application/json")
                            .content("{\"message\":\"What about Spring?\",\"candidateIds\":[999],"
                                    + "\"jobId\":999,\"organizationId\":\"attacker\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.conversationId").value("conversation-1"))
                    .andExpect(jsonPath("$.kind").value("ANSWER"))
                    .andExpect(jsonPath("$.answer").value("Grounded answer [CV-7]."))
                    .andExpect(jsonPath("$.candidates[0].id").value(7))
                    .andExpect(jsonPath("$.citations[0].candidateId").value(7));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void returnsGatewayTimeoutWhenARequiredChatToolTimesOut() throws Exception {
        var actor = actor();
        when(turns.ask(any(), any(), any())).thenThrow(new CvChatException(
                HttpStatus.GATEWAY_TIMEOUT, "CV chat tool execution timed out"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(post("/api/chat/conversations/conversation-1/messages")
                            .contentType("application/json")
                            .content("{\"message\":\"Was this CV processed with OCR?\"}"))
                    .andExpect(status().isGatewayTimeout())
                    .andExpect(jsonPath("$.message").value("CV chat tool execution timed out"))
                    .andExpect(jsonPath("$.path")
                            .value("/api/chat/conversations/conversation-1/messages"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void returnsServiceUnavailableWhenRequiredToolExecutionIsInterrupted() throws Exception {
        var actor = actor();
        when(turns.ask(any(), any(), any())).thenThrow(new CvChatException(
                HttpStatus.SERVICE_UNAVAILABLE, "CV chat tool execution interrupted"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(post("/api/chat/conversations/conversation-1/messages")
                            .contentType("application/json")
                            .content("{\"message\":\"Was this CV processed with OCR?\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value("CV chat tool execution interrupted"))
                    .andExpect(jsonPath("$.path")
                            .value("/api/chat/conversations/conversation-1/messages"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void returnsServiceUnavailableWhenToolConcurrencyCapacityIsExhausted() throws Exception {
        var actor = actor();
        when(turns.ask(any(), any(), any())).thenThrow(new CvChatException(
                HttpStatus.SERVICE_UNAVAILABLE, "CV chat tool execution capacity is unavailable"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(post("/api/chat/conversations/conversation-1/messages")
                            .contentType("application/json")
                            .content("{\"message\":\"Was this CV processed with OCR?\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value("CV chat tool execution capacity is unavailable"))
                    .andExpect(jsonPath("$.path")
                            .value("/api/chat/conversations/conversation-1/messages"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void returnsTheAuthorizedBoundedTimeline() throws Exception {
        var actor = actor();
        when(service.history("conversation-1", actor)).thenReturn(new CvChatConversationHistoryResponse(List.of(
                new CvChatConversationHistoryResponse.TimelineMessage(
                        "USER", "Which Java versions?", List.of(), null, null),
                new CvChatConversationHistoryResponse.TimelineMessage(
                        "ASSISTANT", "Java 17 [CV-7].", List.of(new com.nevgiu.hrai.chat.CvChatResponse.Citation(
                        "CV-7", 7L, 7L, null, "")), CvChatAnswerKind.ANSWER, null),
                new CvChatConversationHistoryResponse.TimelineMessage(
                        "ASSISTANT", "Les éléments ne suffisent pas.", List.of(),
                        CvChatAnswerKind.INSUFFICIENT_EVIDENCE, "fr"))));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, actor.getAuthorities()));
        try {
            mvc.perform(get("/api/chat/conversations/conversation-1/messages"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.messages[0].role").value("USER"))
                    .andExpect(jsonPath("$.messages[1].content").value("Java 17 [CV-7]."))
                    .andExpect(jsonPath("$.messages[1].kind").value("ANSWER"))
                    .andExpect(jsonPath("$.messages[1].citations[0].reference").value("CV-7"))
                    .andExpect(jsonPath("$.messages[2].responseLanguage").value("fr"));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private AppUserPrincipal actor() {
        return new AppUserPrincipal(1L, "owner@example.com", "hash", "tenant-a", true, List.of());
    }
}
