package com.nevgiu.hrai.config;

import com.nevgiu.hrai.security.AccountAdministrationController;
import com.nevgiu.hrai.security.AccountAdministrationService;
import com.nevgiu.hrai.security.audit.SecurityAuditController;

import com.nevgiu.hrai.evaluation.CvEvaluationService;
import com.nevgiu.hrai.evaluation.EvaluationController;
import com.nevgiu.hrai.evaluation.EvaluationHistoryService;

import com.nevgiu.hrai.candidate.CandidateController;
import com.nevgiu.hrai.candidate.CandidateCorrectionService;
import com.nevgiu.hrai.candidate.CandidateDetailsService;
import com.nevgiu.hrai.candidate.CandidateErasureService;
import com.nevgiu.hrai.candidate.CandidateRepository;
import com.nevgiu.hrai.candidate.CvDocumentReprocessingService;
import com.nevgiu.hrai.candidate.CvLegalHoldService;
import com.nevgiu.hrai.candidate.CvOriginalController;
import com.nevgiu.hrai.candidate.CvOriginalService;
import com.nevgiu.hrai.candidate.CvRetentionService;
import com.nevgiu.hrai.candidate.ingestion.CvIngestionService;
import com.nevgiu.hrai.job.JobController;
import com.nevgiu.hrai.job.JobGenerationService;
import com.nevgiu.hrai.job.JobRepository;

import com.nevgiu.hrai.dashboard.DashboardSummaryController;
import com.nevgiu.hrai.dashboard.DashboardSummaryQuery;
import com.nevgiu.hrai.security.AccountSessionService;
import com.nevgiu.hrai.security.AppUserDetailsService;
import com.nevgiu.hrai.security.AuthController;
import com.nevgiu.hrai.security.LoginThrottleService;
import com.nevgiu.hrai.security.PasswordManagementController;
import com.nevgiu.hrai.security.PasswordManagementService;
import com.nevgiu.hrai.security.SessionPolicyProperties;
import com.nevgiu.hrai.security.audit.SecurityAuditService;
import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = DashboardSummaryController.class)
@AutoConfigureMockMvc(addFilters = false)
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class,
        SpringDocWebMvcConfiguration.class, SwaggerConfig.class, SwaggerUiConfigProperties.class,
        SwaggerUiOAuthProperties.class})
class OpenApiConfigurationTest {
    @Autowired MockMvc mvc;
    @MockitoBean DashboardSummaryQuery query;
    @MockitoBean AppUserDetailsService userDetailsService;
    @MockitoBean SecurityAuditService audit;

    @Test
    void doesNotRegisterDocumentationEndpointsWhenDisabled() throws Exception {
        for (String endpoint : new String[]{"/v3/api-docs", "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config", "/swagger-ui.html", "/swagger-ui/index.html"}) {
            mvc.perform(get(endpoint)).andExpect(status().isNotFound());
        }
    }
}

@WebMvcTest(controllers = {DashboardSummaryController.class, AuthController.class, PasswordManagementController.class,
        JobController.class, CandidateController.class, CvOriginalController.class, EvaluationController.class,
        AccountAdministrationController.class, SecurityAuditController.class},
        properties = "APP_OPENAPI_ENABLED=true")
@AutoConfigureMockMvc(addFilters = false)
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class,
        SpringDocWebMvcConfiguration.class, SwaggerConfig.class, SwaggerUiConfigProperties.class,
        SwaggerUiOAuthProperties.class})
class OpenApiEnabledConfigurationTest {
    @Autowired MockMvc mvc;
    @MockitoBean DashboardSummaryQuery query;
    @MockitoBean AppUserDetailsService userDetailsService;
    @MockitoBean SecurityAuditService audit;
    @MockitoBean AuthenticationManager authenticationManager;
    @MockitoBean LoginThrottleService loginThrottle;
    @MockitoBean AccountSessionService sessions;
    @MockitoBean SessionPolicyProperties sessionPolicy;
    @MockitoBean PasswordManagementService passwords;
    @MockitoBean JobGenerationService jobGeneration;
    @MockitoBean JobRepository jobs;
    @MockitoBean CandidateRepository candidates;
    @MockitoBean CvIngestionService ingestion;
    @MockitoBean CandidateErasureService erasure;
    @MockitoBean CandidateDetailsService details;
    @MockitoBean CandidateCorrectionService corrections;
    @MockitoBean CvOriginalService originals;
    @MockitoBean CvLegalHoldService legalHolds;
    @MockitoBean CvRetentionService retention;
    @MockitoBean CvDocumentReprocessingService reprocessing;
    @MockitoBean CvEvaluationService evaluationService;
    @MockitoBean EvaluationHistoryService evaluationHistory;
    @MockitoBean AccountAdministrationService accounts;

    @Test
    void documentsAdminOnlyAccountActionsAndAuditPagination() throws Exception {
        String paths = "$.paths";
        String reset = paths + "['/api/admin/users/{accountId}/password'].put";
        String auditEvents = paths + "['/api/admin/security-events'].get";
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(paths + "['/api/admin/users'].post.responses['201']").exists())
                .andExpect(jsonPath(paths + "['/api/admin/users/{accountId}/roles'].put.responses['409']").exists())
                .andExpect(jsonPath(paths + "['/api/admin/users/{accountId}/status'].put.responses['403']").exists())
                .andExpect(jsonPath(paths + "['/api/admin/users/{accountId}/sessions/revoke'].post").exists())
                .andExpect(jsonPath(paths + "['/api/admin/users/{accountId}/lockout/unlock'].post").exists())
                .andExpect(jsonPath(reset + ".security[0].sessionCookie").exists())
                .andExpect(jsonPath(reset + ".parameters[?(@.name == 'X-XSRF-TOKEN')].in").value(
                        org.hamcrest.Matchers.contains("header")))
                .andExpect(jsonPath(reset + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(auditEvents + ".parameters[?(@.name == 'size')].schema.default").value(
                        org.hamcrest.Matchers.contains(50)))
                .andExpect(jsonPath(auditEvents + ".responses['403']").exists())
                .andExpect(jsonPath("$.components.schemas.CreateAccountRequest.properties.password.writeOnly").value(true))
                .andExpect(jsonPath("$.components.schemas.ResetPasswordRequest.properties.newPassword.writeOnly").value(true));
        verifyNoInteractions(accounts, audit);
    }

    @Test
    void describesEvaluationAndDashboardContracts() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/evaluations'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/api/evaluations'].post.parameters[0].name").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.paths['/api/evaluations'].post.responses['422']").exists())
                .andExpect(jsonPath("$.paths['/api/dashboard/summary'].get.responses['200'].headers['Cache-Control']").exists())
                .andExpect(jsonPath("$.paths['/api/dashboard/evaluations'].get.security[0].sessionCookie").exists())
                .andExpect(jsonPath("$.paths['/api/dashboard/unevaluated-candidates'].get.responses['404']").exists())
                .andExpect(jsonPath("$.components.schemas.DashboardSummary.properties.currentCandidateJobPairs.description").exists());
        verifyNoInteractions(evaluationService, evaluationHistory, query);
    }

    @Test
    void describesJobApprovalAndCvLifecycle() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/jobs/generate'].post").exists())
                .andExpect(jsonPath("$.paths['/api/jobs/approve'].post.security[0].sessionCookie").exists())
                .andExpect(jsonPath("$.paths['/api/candidates/import'].post.requestBody.content['multipart/form-data']").exists())
                .andExpect(jsonPath("$.paths['/api/candidates/import'].post.responses['201'].content").exists())
                .andExpect(jsonPath("$.paths['/api/candidates/import/archive'].post.responses['413']").exists())
                .andExpect(jsonPath("$.paths['/api/cv-documents/{documentId}/original'].get.responses['200'].content['application/pdf'].schema.format").value("binary"))
                .andExpect(jsonPath("$.paths['/api/cv-documents/{documentId}/original'].delete.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/api/cv-documents/{documentId}/reprocess'].post.responses['204'].content").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/candidates/{candidateId}'].delete.requestBody").exists());
    }

    @Test
    void describesAuthOperationsAndDistinguishesErrorShapes() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/auth/csrf'].get.parameters").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/auth/login'].post.parameters[0].in").value("header"))
                .andExpect(jsonPath("$.paths['/api/auth/login'].post.parameters[0].name").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.paths['/api/auth/login'].post.responses['429'].headers['Retry-After']").exists())
                .andExpect(jsonPath("$.paths['/api/auth/me'].get.security[0].sessionCookie").exists())
                .andExpect(jsonPath("$.paths['/api/auth/logout'].post.responses['204'].content").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/auth/password'].put.responses['200'].content").doesNotExist())
                .andExpect(jsonPath("$.components.securitySchemes.sessionCookie.name").value("SESSION"))
                .andExpect(jsonPath("$.components.schemas.ApiError.properties.validationErrors").exists())
                .andExpect(jsonPath("$.components.schemas.SecurityError.properties.status").exists())
                .andExpect(jsonPath("$.components.schemas.SecurityError.properties.validationErrors").doesNotExist());
    }

    @Test
    void generatesTheContractWithoutInvokingTheDashboardQuery() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").isString())
                .andExpect(jsonPath("$.paths['/api/dashboard/summary'].get").exists());
        verifyNoInteractions(query);
    }

    @Test
    void exposesSwaggerUiForInspectionOnly() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supportedSubmitMethods").isEmpty());
    }
}
