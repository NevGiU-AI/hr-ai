package com.nevgiu.hrai.dashboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

@Repository
public class DashboardSummaryQuery {
    public enum GroupBy { PAIR, CANDIDATE }

    private static final String CURRENT_SCOPE = """
            from candidate_evaluations e
            join candidates c on c.id = e.candidate_id and c.organization_id = :tenant
            join jobs j on j.id = e.job_id and j.organization_id = :tenant
            where e.organization_id = :tenant and e.invalidated_at is null
              and (:jobId is null or e.job_id = :jobId)
            """;

    private static final String SQL = """
            select
                -- Job selection scopes evaluation counts, not these two organization-wide totals.
                (select count(*) from jobs where organization_id = :tenant) as approved_jobs,
                (select count(*) from candidates where organization_id = :tenant) as candidate_records,
                -- A candidate can contribute several pairs but only one evaluated-candidate count.
                count(distinct pairs.candidate_id) as evaluated_candidates,
                count(*) as current_pairs,
                exists (select 1 from jobs where id = :jobId and organization_id = :tenant) as visible_job
            from (
                -- Reruns append rows; count each current candidate-job combination only once.
                select distinct e.candidate_id, e.job_id
                %s
            ) pairs
            """.formatted(CURRENT_SCOPE);

    private static final String EVALUATIONS_SQL = """
            with ranked as (
                select e.id as evaluation_id, e.candidate_id, e.job_id, e.created_at,
                    -- Group by candidate alone (constant 0), or by candidate and job.
                    -- Rank the newest current evaluation first, using its ID to break timestamp ties.
                    row_number() over (
                        partition by e.candidate_id, case when :onePerCandidate then 0 else e.job_id end
                        order by e.created_at desc nulls last, e.id desc
                    ) as position
                %s
            ), totals as (
                -- Count the surviving groups before pagination so this total matches the corresponding card.
                -- Check job visibility independently: an authorized job may have no current evaluations.
                select count(*) as total,
                    exists (select 1 from jobs where id = :jobId and organization_id = :tenant) as visible_job
                from ranked where position = 1
            ), page_rows as (
                -- Use a stable order across pages, including when creation timestamps tie.
                select evaluation_id, candidate_id, job_id, created_at
                from ranked where position = 1
                order by created_at desc nulls last, evaluation_id desc
                limit :size offset :offset
            )
            select totals.total, totals.visible_job, p.evaluation_id, p.candidate_id, p.job_id,
                c.name as candidate_name, j.title as job_title, p.created_at
            -- Keep the metadata row even if the requested page has no entries.
            from totals left join page_rows p on true
            -- Fetch display labels only for the selected page without changing grouping or totals.
            left join candidates c on c.id = p.candidate_id and c.organization_id = :tenant
            left join jobs j on j.id = p.job_id and j.organization_id = :tenant
            order by p.created_at desc nulls last, p.evaluation_id desc
            """.formatted(CURRENT_SCOPE);

    private static final String JOB_ACTIVITY_SQL = """
            with counts as (
                -- Reuse the summary's tenant and current-row checks; repeat evaluations count only once per job.
                select e.job_id, count(distinct e.candidate_id) as evaluated_candidates
                %s
                group by e.job_id
            )
            -- Start from approved jobs so jobs without current evaluations are still eligible with a count of zero.
            select j.id, j.title, coalesce(counts.evaluated_candidates, 0) as evaluated_candidates
            from jobs j left join counts on counts.job_id = j.id
            where j.organization_id = :tenant
            order by evaluated_candidates desc, j.id
            limit 10
            """.formatted(CURRENT_SCOPE);

    private final NamedParameterJdbcTemplate jdbc;

    private static final String COVERAGE_SQL = """
            with missing as (
                -- Begin with the same organization-wide candidate population as the summary.
                -- Exclude a candidate only if the selected job has a current tenant-scoped evaluation.
                select c.id, c.name from candidates c
                join jobs j on j.id = :jobId and j.organization_id = :tenant
                where c.organization_id = :tenant and not exists (
                    select 1 from candidate_evaluations e
                    where e.candidate_id = c.id and e.job_id = j.id
                      and e.organization_id = :tenant and e.invalidated_at is null
                )
            ), totals as (
                select count(*) as total,
                    exists (select 1 from jobs where id = :jobId and organization_id = :tenant) as visible_job
                from missing
            ), page_rows as (
                select id, name from missing order by id limit :size offset :offset
            )
            -- Return the total even when the requested page is empty.
            select totals.total, totals.visible_job, p.id, p.name
            from totals left join page_rows p on true order by p.id
            """;

    /**
     * Returns organization candidate records without a current evaluation for the selected job.
     * This is a coverage gap, not an applicant list: no application to that job is required.
     */
    public DashboardCoveragePage unevaluatedCandidates(String tenant, long jobId, int page, int size) {
        var parameters = page(scope(tenant, jobId), page, size);
        return jdbc.query(COVERAGE_SQL, parameters, rs -> {
            rs.next();
            requireVisibleJob(jobId, rs.getBoolean("visible_job"));
            long total = rs.getLong("total");
            var items = new ArrayList<DashboardCoveragePage.Entry>();
            do {
                long id = rs.getLong("id");
                if (!rs.wasNull()) items.add(new DashboardCoveragePage.Entry(id, rs.getString("name")));
            } while (rs.next());
            return new DashboardCoveragePage(total, page, size, List.copyOf(items));
        });
    }

    public DashboardSummaryQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<DashboardJobActivity> jobActivity(String tenant) {
        return jdbc.query(JOB_ACTIVITY_SQL, scope(tenant, null), (rs, row) ->
                new DashboardJobActivity(rs.getLong("id"), rs.getString("title"), rs.getLong("evaluated_candidates")));
    }

    public DashboardSummary read(String tenant, Long jobId) {
        var parameters = scope(tenant, jobId);
        // All counts share one SQL snapshot. The linked tenant checks also exclude inconsistent legacy rows.
        // Validate the optional job against that same snapshot; absent and foreign jobs are indistinguishable.
        return jdbc.queryForObject(SQL, parameters, (rs, row) -> {
            requireVisibleJob(jobId, rs.getBoolean("visible_job"));
            return new DashboardSummary(rs.getLong("approved_jobs"), rs.getLong("candidate_records"),
                    rs.getLong("evaluated_candidates"), rs.getLong("current_pairs"));
        });
    }

    public DashboardEvaluationPage evaluations(String tenant, Long jobId, GroupBy groupBy, int page, int size) {
        var parameters = page(scope(tenant, jobId), page, size)
                .addValue("onePerCandidate", groupBy == GroupBy.CANDIDATE);
        // The left join preserves the total even for a page beyond the last matching row.
        return jdbc.query(EVALUATIONS_SQL, parameters, rs -> {
            rs.next();
            requireVisibleJob(jobId, rs.getBoolean("visible_job"));
            long total = rs.getLong("total");
            var items = new ArrayList<DashboardEvaluationPage.Entry>();
            do {
                long evaluationId = rs.getLong("evaluation_id");
                if (!rs.wasNull()) {
                    var createdAt = rs.getTimestamp("created_at");
                    items.add(new DashboardEvaluationPage.Entry(
                            rs.getLong("candidate_id"), rs.getLong("job_id"), evaluationId,
                            rs.getString("candidate_name"), rs.getString("job_title"),
                            createdAt == null ? null : createdAt.toInstant()));
                }
            } while (rs.next());
            return new DashboardEvaluationPage(total, page, size, List.copyOf(items));
        });
    }

    private MapSqlParameterSource page(MapSqlParameterSource parameters, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a nonnegative page and a size from 1 to 100.");
        }
        return parameters.addValue("size", size).addValue("offset", (long) page * size);
    }

    private MapSqlParameterSource scope(String tenant, Long jobId) {
        if (jobId != null && jobId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job ID must be positive.");
        }
        return new MapSqlParameterSource("tenant", tenant).addValue("jobId", jobId, Types.BIGINT);
    }

    private void requireVisibleJob(Long jobId, boolean visible) {
        if (jobId != null && !visible) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found.");
        }
    }
}
