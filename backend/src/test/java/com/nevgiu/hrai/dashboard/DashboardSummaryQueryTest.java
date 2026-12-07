package com.nevgiu.hrai.dashboard;

import com.nevgiu.hrai.candidate.Candidate;
import com.nevgiu.hrai.candidate.CandidateRepository;
import com.nevgiu.hrai.evaluation.CandidateEvaluation;
import com.nevgiu.hrai.evaluation.CandidateEvaluationRepository;
import com.nevgiu.hrai.job.Job;
import com.nevgiu.hrai.job.JobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.nevgiu.hrai.dashboard.DashboardSummaryQuery.GroupBy.CANDIDATE;
import static com.nevgiu.hrai.dashboard.DashboardSummaryQuery.GroupBy.PAIR;

@DataJpaTest(properties = {
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
@Import(DashboardSummaryQuery.class)
class DashboardSummaryQueryTest {
    @Autowired DashboardSummaryQuery query;
    @Autowired CandidateRepository candidates;
    @Autowired JobRepository jobs;
    @Autowired CandidateEvaluationRepository evaluations;

    @Test
    void countsDistinctCurrentPairsWithoutChangingOrganizationTotalsWhenFiltered() {
        var a = candidate("a");
        var b = candidate("a");
        var foreignCandidate = candidate("b");
        var x = job("a");
        var y = job("a");
        var foreignJob = job("b");

        var first = evaluation("a", a, x, false);
        var second = evaluation("a", a, x, false);
        evaluation("a", a, x, true);
        var third = evaluation("a", a, y, false);
        evaluation("a", b, x, true);
        evaluation("b", foreignCandidate, foreignJob, false);
        // Even a row marked with our tenant cannot count if either related record belongs elsewhere.
        evaluation("a", b, foreignJob, false);
        evaluation("a", foreignCandidate, x, false);
        evaluations.flush();

        assertThat(query.read("a", null)).isEqualTo(new DashboardSummary(2, 2, 1, 2));
        assertThat(query.read("a", x.getId())).isEqualTo(new DashboardSummary(2, 2, 1, 1));
        var coverage = query.unevaluatedCandidates("a", x.getId(), 0, 1);
        assertThat(coverage.total()).isEqualTo(1);
        assertThat(coverage.items()).containsExactly(new DashboardCoveragePage.Entry(b.getId(), b.getName()));
        assertThat(query.unevaluatedCandidates("a", x.getId(), 1, 1))
                .isEqualTo(new DashboardCoveragePage(1, 1, 1, java.util.List.of()));
        assertThatThrownBy(() -> query.unevaluatedCandidates("a", foreignJob.getId(), 0, 25))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(query.read("empty", null)).isEqualTo(new DashboardSummary(0, 0, 0, 0));
        assertRejected(foreignJob.getId(), HttpStatus.NOT_FOUND);
        assertRejected(Long.MAX_VALUE, HttpStatus.NOT_FOUND);
        assertRejected(0L, HttpStatus.BAD_REQUEST);

        var pairs = query.evaluations("a", null, PAIR, 0, 1);
        assertThat(pairs.total()).isEqualTo(query.read("a", null).currentCandidateJobPairs());
        assertThat(pairs.items()).containsExactly(new DashboardEvaluationPage.Entry(a.getId(), y.getId(), third.getId(),
                a.getName(), y.getTitle(), third.getCreatedAt()));
        assertThat(query.evaluations("a", null, PAIR, 1, 1).items())
                .containsExactly(new DashboardEvaluationPage.Entry(a.getId(), x.getId(), second.getId(),
                        a.getName(), x.getTitle(), second.getCreatedAt()));
        var beyondLastPage = query.evaluations("a", null, PAIR, 2, 1);
        assertThat(beyondLastPage.total()).isEqualTo(2);
        assertThat(beyondLastPage.items()).isEmpty();
        var byCandidate = query.evaluations("a", null, CANDIDATE, 0, 25);
        assertThat(byCandidate.total()).isEqualTo(query.read("a", null).candidatesWithCurrentEvaluation());
        assertThat(byCandidate.items()).containsExactlyElementsOf(pairs.items());
        var filtered = query.evaluations("a", x.getId(), PAIR, 0, 25);
        assertThat(filtered.total()).isEqualTo(query.read("a", x.getId()).currentCandidateJobPairs());
        assertThat(filtered.items()).extracting(DashboardEvaluationPage.Entry::evaluationId).containsExactly(second.getId());
        assertThatThrownBy(() -> query.evaluations("a", foreignJob.getId(), PAIR, 0, 25))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        first.setInvalidatedAt(Instant.now());
        second.setInvalidatedAt(Instant.now());
        evaluations.flush();
        assertThat(query.read("a", x.getId())).isEqualTo(new DashboardSummary(2, 2, 0, 0));
        assertThat(query.unevaluatedCandidates("a", x.getId(), 0, 25).total()).isEqualTo(2);
        assertThat(query.evaluations("a", x.getId(), PAIR, 0, 25))
                .isEqualTo(new DashboardEvaluationPage(0, 0, 25, java.util.List.of()));
        assertThat(query.read("a", null)).isEqualTo(new DashboardSummary(2, 2, 1, 1));
    }

    private void assertRejected(Long jobId, HttpStatus status) {
        assertThatThrownBy(() -> query.read("a", jobId))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(status));
    }

    private Candidate candidate(String tenant) {
        var candidate = new Candidate();
        candidate.setOrganizationId(tenant);
        candidate.setName("Candidate in " + tenant);
        return candidates.save(candidate);
    }

    private Job job(String tenant) {
        var job = new Job();
        job.setOrganizationId(tenant);
        job.setTitle("Approved role in " + tenant);
        return jobs.save(job);
    }

    private CandidateEvaluation evaluation(String tenant, Candidate candidate, Job job, boolean stale) {
        var evaluation = new CandidateEvaluation();
        evaluation.setOrganizationId(tenant);
        evaluation.setCandidate(candidate);
        evaluation.setJob(job);
        // All evaluations share a creation time so ordering must use the evaluation ID as a tie-breaker.
        evaluation.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        if (stale) evaluation.setInvalidatedAt(Instant.now());
        return evaluations.save(evaluation);
    }
}
