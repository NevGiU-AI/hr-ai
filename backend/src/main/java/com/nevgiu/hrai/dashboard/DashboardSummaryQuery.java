package com.nevgiu.hrai.dashboard;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Types;

@Repository
public class DashboardSummaryQuery {
    private static final String SQL = """
            select
                (select count(*) from jobs where organization_id = :tenant) as approved_jobs,
                (select count(*) from candidates where organization_id = :tenant) as candidate_records,
                count(distinct pairs.candidate_id) as evaluated_candidates,
                count(*) as current_pairs,
                exists (select 1 from jobs where id = :jobId and organization_id = :tenant) as visible_job
            from (
                select distinct e.candidate_id, e.job_id
                from candidate_evaluations e
                join candidates c on c.id = e.candidate_id and c.organization_id = :tenant
                join jobs j on j.id = e.job_id and j.organization_id = :tenant
                where e.organization_id = :tenant and e.invalidated_at is null
                  and (:jobId is null or e.job_id = :jobId)
            ) pairs
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public DashboardSummaryQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public DashboardSummary read(String tenant, Long jobId) {
        if (jobId != null && jobId < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Job ID must be positive.");
        }
        var parameters = new MapSqlParameterSource("tenant", tenant).addValue("jobId", jobId, Types.BIGINT);
        // All counts share one SQL snapshot. The linked tenant checks also exclude inconsistent legacy rows.
        // Validate the optional job against that same snapshot; absent and foreign jobs are indistinguishable.
        return jdbc.queryForObject(SQL, parameters, (rs, row) -> {
            if (jobId != null && !rs.getBoolean("visible_job")) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found.");
            }
            return new DashboardSummary(rs.getLong("approved_jobs"), rs.getLong("candidate_records"),
                    rs.getLong("evaluated_candidates"), rs.getLong("current_pairs"));
        });
    }
}
