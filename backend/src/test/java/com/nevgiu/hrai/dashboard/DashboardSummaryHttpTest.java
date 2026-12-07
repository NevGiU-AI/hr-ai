package com.nevgiu.hrai.dashboard;

import com.nevgiu.hrai.security.AppUserDetailsService;
import com.nevgiu.hrai.security.AppUserPrincipal;
import com.nevgiu.hrai.security.SecurityConfig;
import com.nevgiu.hrai.security.audit.SecurityAuditService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(DashboardSummaryController.class)
@Import(SecurityConfig.class)
class DashboardSummaryHttpTest {
    private static final String URL = "/api/dashboard/summary";

    @Autowired MockMvc mvc;
    @MockitoBean DashboardSummaryQuery query;
    @MockitoBean AppUserDetailsService userDetailsService;
    @MockitoBean SecurityAuditService audit;

    @Test
    void requiresAuthentication() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        verifyNoInteractions(query);
    }

    @Test
    void rejectsAccountsWithoutDashboardAccess() throws Exception {
        mvc.perform(get(URL).with(user(principal("ROLE_OTHER")))).andExpect(status().isForbidden());
        verifyNoInteractions(query);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_RECRUITER", "ROLE_REVIEWER"})
    void returnsNonCacheableCountsScopedToTheAuthenticatedOrganization(String role) throws Exception {
        when(query.read("tenant-a", null)).thenReturn(new DashboardSummary(2, 2, 1, 2));
        mvc.perform(get(URL).param("organizationId", "tenant-b").with(user(principal(role))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.approvedJobs").value(2))
                .andExpect(jsonPath("$.candidateRecords").value(2))
                .andExpect(jsonPath("$.candidatesWithCurrentEvaluation").value(1))
                .andExpect(jsonPath("$.currentCandidateJobPairs").value(2));
    }

    @Test
    void forwardsTheOptionalJobFilter() throws Exception {
        when(query.read("tenant-a", 7L)).thenReturn(new DashboardSummary(2, 2, 1, 1));
        mvc.perform(get(URL).param("jobId", "7").with(user(principal("ROLE_RECRUITER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentCandidateJobPairs").value(1));
    }

    @Test
    void rejectsMalformedJobIdBeforeQuerying() throws Exception {
        mvc.perform(get(URL).param("jobId", "not-a-number").with(user(principal("ROLE_RECRUITER"))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(query);
    }

    @Test
    void mapsNonPositiveJobIdToBadRequest() throws Exception {
        when(query.read("tenant-a", 0L))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job ID must be positive."));
        mvc.perform(get(URL).param("jobId", "0").with(user(principal("ROLE_RECRUITER"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mapsUnknownAndForeignJobsToTheSameNotFoundResponse() throws Exception {
        // The query integration test verifies that both database cases produce this same error.
        for (long id : List.of(7L, 8L)) {
            when(query.read("tenant-a", id))
                    .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found."));
        }
        assertThat(notFoundBody(7L)).isEqualTo(notFoundBody(8L));
    }

    private String notFoundBody(long id) throws Exception {
        return mvc.perform(get(URL).param("jobId", Long.toString(id)).with(user(principal("ROLE_RECRUITER"))))
                .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
    }

    private AppUserPrincipal principal(String role) {
        return new AppUserPrincipal(1L, "recruiter@example.test", "", "tenant-a", true,
                List.of(new SimpleGrantedAuthority(role)));
    }
}
