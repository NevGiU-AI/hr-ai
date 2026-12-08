package com.nevgiu.hrai.dashboard;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Types;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class DashboardPostgresTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

    @Test
    void reconcilesDashboardCountsAndCollectsPlansOnMigratedPostgres() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(source).load();
        flyway.migrate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("11");
        var jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(jdbc);
        var dashboard = new DashboardSummaryQuery(named);

        jdbc.update("insert into candidates (id, organization_id) select n, 'tenant-' || ((n-1)/1000) "
                + "from generate_series(1, 100000) as series(n)");
        jdbc.update("insert into jobs (id, organization_id) select n, 'tenant-' || ((n-1)/100) "
                + "from generate_series(1, 10000) as series(n)");
        // Seed two jobs per candidate and a repeat on the first job. Some repeats are stale.
        jdbc.update("""
                insert into candidate_evaluations (organization_id, candidate_id, job_id, created_at, invalidated_at,
                    skills_match_score, experience_relevance_score, education_fit_score, achievement_impact_score,
                    keyword_density_score, employment_gap_score, readability_score, ai_confidence_score, overall_fit_score)
                select c.organization_id, c.id, ((c.id-1)/1000)*100+((c.id-1+case when k=2 then 1 else 0 end)%100)+1,
                    timestamptz '2026-01-01 00:00Z' + k * interval '1 minute',
                    case when k=3 and c.id%5=0 then timestamptz '2026-02-01 00:00Z' end,
                    0,0,0,0,0,0,0,0,0
                from candidates c cross join generate_series(1,3) as revision(k)
                """);
        for (String table : new String[]{"candidates", "jobs", "candidate_evaluations"}) {
            jdbc.execute("analyze " + table);
        }

        verify(dashboard, named, null, new DashboardSummary(100, 1000, 1000, 2000));
        verify(dashboard, named, 1L, new DashboardSummary(100, 1000, 20, 20));
        var activity = dashboard.jobActivity("tenant-0");
        assertThat(activity).hasSize(10);
        assertThat(activity.getFirst().jobId()).isEqualTo(1L);
        assertThat(activity).allSatisfy(job -> assertThat(job.evaluatedCandidates()).isEqualTo(20L));

        jdbc.update("update candidate_evaluations set invalidated_at = now() where organization_id = 'tenant-0'");
        assertThat(dashboard.jobActivity("tenant-0")).hasSize(10)
                .allSatisfy(job -> assertThat(job.evaluatedCandidates()).isZero());
        assertThat(dashboard.jobActivity("missing-tenant")).isEmpty();
    }

    private void verify(DashboardSummaryQuery dashboard, NamedParameterJdbcTemplate named, Long jobId,
                        DashboardSummary expected) {
        var summary = dashboard.read("tenant-0", jobId);
        assertThat(summary).isEqualTo(expected);
        if (jobId != null) {
            var coverage = dashboard.unevaluatedCandidates("tenant-0", jobId, 0, 25);
            assertThat(coverage.total()).isEqualTo(summary.candidateRecords() - summary.candidatesWithCurrentEvaluation());
            assertThat(coverage.items()).hasSize(25);
        }
        var parameters = new MapSqlParameterSource("tenant", "tenant-0").addValue("jobId", jobId, Types.BIGINT)
                .addValue("size", 25).addValue("offset", 0L);
        explain(named, parameters, jobId, "SQL");
        for (var group : DashboardSummaryQuery.GroupBy.values()) {
            boolean candidateOnly = group == DashboardSummaryQuery.GroupBy.CANDIDATE;
            var page = dashboard.evaluations("tenant-0", jobId, group, 0, 25);
            assertThat(page.total()).isEqualTo(candidateOnly
                    ? summary.candidatesWithCurrentEvaluation() : summary.currentCandidateJobPairs());
            assertThat(page.items()).hasSize((int) Math.min(25, page.total()));
            parameters.addValue("onePerCandidate", candidateOnly);
            explain(named, parameters, jobId, "EVALUATIONS_SQL");
        }
    }

    private void explain(NamedParameterJdbcTemplate named, MapSqlParameterSource parameters, Long jobId, String field) {
        // Explain the same SQL the dashboard executes, with JDBC bindings instead of inlined literals.
        // Do not assert a specific plan node: planner choices depend on statistics and environment.
        var sql = (String) ReflectionTestUtils.getField(DashboardSummaryQuery.class, field);
        var plan = named.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, parameters, String.class);
        System.out.printf("Dashboard %s job=%s candidateOnly=%s%n%s%n",
                field, jobId, parameters.getValues().get("onePerCandidate"), String.join("\n", plan));
    }
}
