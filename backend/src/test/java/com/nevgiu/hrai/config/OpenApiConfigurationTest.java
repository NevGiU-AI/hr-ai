package com.nevgiu.hrai.config;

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

@WebMvcTest(controllers = {DashboardSummaryController.class, AuthController.class, PasswordManagementController.class},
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
