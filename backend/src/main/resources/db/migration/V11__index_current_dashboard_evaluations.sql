-- Dashboard reads always scope by organization and may narrow to one job.
-- Keep invalidated evaluations out of the index; candidate_id supports pair grouping.
CREATE INDEX IF NOT EXISTS idx_candidate_evaluations_dashboard_current
    ON candidate_evaluations (organization_id, job_id, candidate_id)
    WHERE invalidated_at IS NULL;
