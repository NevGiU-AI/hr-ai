package com.nevgiu.hrai.chat;

import com.nevgiu.hrai.candidate.CandidateIdentity;
import com.nevgiu.hrai.job.JobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.ai.chat.messages.Message;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class CvChatComparisonService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CvChatComparisonService.class);
    private static final String INSUFFICIENT_EVIDENCE_MESSAGE =
            "The available CV evidence does not provide enough information to compare every selected candidate.";
    private static final String OUT_OF_SCOPE_MESSAGE =
            "I can only compare selected candidates using job-relevant, authorized CV evidence. "
                    + "I cannot provide or infer protected or sensitive personal characteristics.";
    private static final int MINIMUM_CANDIDATES = 2;
    private static final int MAXIMUM_CANDIDATES = 5;

    private final CvChatEvidenceService evidenceService;
    private final CvChatQuestionPolicy questionPolicy;
    private final CvChatComparisonModel model;
    private final JobRepository jobs;

    private final CvChatStageTimers stageTimers;

    public CvChatComparisonService(CvChatEvidenceService evidenceService, CvChatQuestionPolicy questionPolicy,
                                   CvChatComparisonModel model, JobRepository jobs, CvChatStageTimers stageTimers) {
        this.evidenceService = evidenceService;
        this.questionPolicy = questionPolicy;
        this.model = model;
        this.jobs = jobs;
        this.stageTimers = stageTimers;
    }

    public CvChatComparisonResponse compare(List<Long> requestedCandidateIds, String question, Long requestedJobId,
                                            String organizationId) {
        return compare(requestedCandidateIds, question, requestedJobId, organizationId, List.of());
    }

    /** Uses history as conversational context only; every candidate and optional job is still reauthorized here. */
    public CvChatComparisonResponse compare(List<Long> requestedCandidateIds, String question, Long requestedJobId,
                                            String organizationId, List<Message> history) {
        return stageTimers.measure(CvChatStageTimers.Stage.COMPARISON,
                () -> compareWithinScope(requestedCandidateIds, question, requestedJobId, organizationId, history));
    }

    private CvChatComparisonResponse compareWithinScope(List<Long> requestedCandidateIds, String question,
                                                        Long requestedJobId, String organizationId,
                                                        List<Message> history) {
        List<Long> candidateIds = distinctIds(requestedCandidateIds);
        String normalizedQuestion = question.trim();
        String contextualQuestion = CvChatFollowUpContext.contextualQuestion(normalizedQuestion, history);

        // Authorize the entire set before policy or evidence work. One missing/cross-tenant ID fails the whole request
        // with the same generic response, preventing partial disclosure about which IDs belong to this organization.
        List<CandidateIdentity> candidates = candidateIds.stream()
                .map(id -> evidenceService.authorizeCandidate(id, organizationId))
                .toList();
        CvChatComparisonJobContext jobContext = authorizeJob(requestedJobId, organizationId);
        CvChatQuestionPolicyResult policyResult;
        try {
            policyResult = questionPolicy.classifySelectedCandidateComparison(
                    contextualQuestion, jobContext != null);
        } catch (RuntimeException failure) {
            LOGGER.warn("CV comparison question policy failed for organizationId={} candidateCount={} failureType={}",
                    organizationId, candidateIds.size(), failure.getClass().getSimpleName());
            throw new CvChatException(HttpStatus.BAD_GATEWAY, "CV chat question policy is unavailable");
        }
        if (policyResult != CvChatQuestionPolicyResult.JOB_RELEVANT) {
            LOGGER.info("CV comparison rejected for organizationId={} candidateCount={} stage={} policyResult={}",
                    organizationId, candidateIds.size(), "PRE_RETRIEVAL_POLICY", policyResult);
            return response(CvChatAnswerKind.OUT_OF_SCOPE, OUT_OF_SCOPE_MESSAGE, candidates, List.of());
        }

        // Normalize once and reuse the exact same search intent for every selected candidate. Normalizing separately
        // would allow provider variation to give otherwise comparable candidates different retrieval queries.
        String retrievalIntent = jobContext == null
                ? contextualQuestion
                : contextualQuestion + "\n\nAUTHORIZED APPROVED JOB REQUIREMENTS:\n" + jobContext.promptText();
        List<String> retrievalQueries = evidenceService.prepareRetrievalQueries(retrievalIntent, organizationId);
        List<CvChatEvidence> evidence = new ArrayList<>();
        for (Long candidateId : candidateIds) {
            List<CvChatEvidence> candidateEvidence = evidenceService.find(
                    candidateId, retrievalQueries, organizationId);
            // A fair comparison must have relevant evidence for every selected person; never let the model convert a
            // retrieval miss into a negative claim about that candidate.
            if (candidateEvidence.isEmpty()) {
                return response(CvChatAnswerKind.INSUFFICIENT_EVIDENCE, INSUFFICIENT_EVIDENCE_MESSAGE, candidates, List.of());
            }
            evidence.addAll(candidateEvidence);
        }

        String answer;
        try {
            answer = history.isEmpty()
                    ? model.compare(normalizedQuestion, candidates, List.copyOf(evidence), jobContext)
                    : model.compare(normalizedQuestion, candidates, List.copyOf(evidence), jobContext, history);
        } catch (RuntimeException failure) {
            LOGGER.warn("CV comparison provider failed for organizationId={} candidateCount={} failureType={}",
                    organizationId, candidateIds.size(), failure.getClass().getSimpleName());
            throw new CvChatException(HttpStatus.BAD_GATEWAY, "CV chat provider is unavailable");
        }
        if (answer == null || answer.isBlank()) {
            throw new CvChatException(HttpStatus.BAD_GATEWAY, "CV chat provider returned an empty response");
        }
        String normalizedAnswer = answer.trim();
        if (CvChatModel.OUT_OF_SCOPE.equals(normalizedAnswer)) {
            // Distinguish an answer-model control result from the earlier question-policy decision without logging the
            // recruiter question, generated answer, candidate names, or CV evidence.
            LOGGER.info("CV comparison rejected for organizationId={} candidateCount={} stage={} policyResult={}",
                    organizationId, candidateIds.size(), "ANSWER_MODEL_POLICY", CvChatModel.OUT_OF_SCOPE);
            return response(CvChatAnswerKind.OUT_OF_SCOPE, OUT_OF_SCOPE_MESSAGE, candidates, List.of());
        }
        if (CvChatModel.INSUFFICIENT_EVIDENCE.equals(normalizedAnswer)) {
            return response(CvChatAnswerKind.INSUFFICIENT_EVIDENCE, INSUFFICIENT_EVIDENCE_MESSAGE, candidates, List.of());
        }

        // Some providers occasionally append the protocol token on its own final line after an otherwise grounded
        // comparison. The token is an application/model control signal, not user-facing prose. Remove only that exact
        // terminal line; never rewrite an occurrence embedded in ordinary answer text.
        String displayAnswer = removeTrailingControlLine(normalizedAnswer, CvChatModel.INSUFFICIENT_EVIDENCE);
        if (displayAnswer.isBlank()) {
            return response(CvChatAnswerKind.INSUFFICIENT_EVIDENCE, INSUFFICIENT_EVIDENCE_MESSAGE, candidates, List.of());
        }

        List<CvChatResponse.Citation> citations = CvChatCitations.fromAnswer(displayAnswer, evidence);
        Set<Long> citedCandidateIds = citations.stream()
                .map(CvChatResponse.Citation::candidateId)
                .collect(java.util.stream.Collectors.toSet());
        if (!citedCandidateIds.containsAll(candidateIds)) {
            // Retrieval found evidence for every candidate, but the generated comparison did not cite every person.
            // Treat that as insufficient evidence rather than exposing a partial or potentially unfair comparison.
            // The log records only counts and tenant scope—never the question, answer, or CV evidence.
            LOGGER.info("CV comparison rejected for organizationId={} candidateCount={} stage={} citedCandidateCount={}",
                    organizationId, candidateIds.size(), "CITATION_COVERAGE", citedCandidateIds.size());
            return response(CvChatAnswerKind.INSUFFICIENT_EVIDENCE, INSUFFICIENT_EVIDENCE_MESSAGE, candidates, List.of());
        }
        return response(CvChatAnswerKind.ANSWER, displayAnswer, candidates, citations);
    }

    private CvChatComparisonJobContext authorizeJob(Long requestedJobId, String organizationId) {
        if (requestedJobId == null) {
            return null;
        }
        // Missing and cross-tenant IDs intentionally share one result so callers cannot enumerate another tenant's
        // approved jobs. Only bounded comparison-relevant fields leave this authorization boundary.
        return jobs.findByIdAndOrganizationId(requestedJobId, organizationId)
                .map(CvChatComparisonJobContext::from)
                .orElseThrow(() -> new CvChatException(HttpStatus.NOT_FOUND, "Approved job not found"));
    }

    private List<Long> distinctIds(List<Long> requestedCandidateIds) {
        // Bean validation protects the HTTP boundary, while this check also protects callers that invoke the service
        // directly (for example, a future messaging adapter or scheduled workflow).
        if (requestedCandidateIds == null
                || requestedCandidateIds.size() < MINIMUM_CANDIDATES
                || requestedCandidateIds.size() > MAXIMUM_CANDIDATES) {
            throw new CvChatException(HttpStatus.BAD_REQUEST, "Select between 2 and 5 candidates");
        }
        LinkedHashSet<Long> distinct = new LinkedHashSet<>(requestedCandidateIds);
        if (distinct.size() != requestedCandidateIds.size()) {
            throw new CvChatException(HttpStatus.BAD_REQUEST, "Candidate IDs must be distinct");
        }
        return List.copyOf(distinct);
    }

    private CvChatComparisonResponse response(CvChatAnswerKind kind, String answer, List<CandidateIdentity> candidates,
                                              List<CvChatResponse.Citation> citations) {
        List<CvChatComparisonResponse.CandidateOption> options = candidates.stream()
                .map(candidate -> new CvChatComparisonResponse.CandidateOption(
                        candidate.id(), candidate.name(), candidate.currentTitle()))
                .toList();
        if (kind == CvChatAnswerKind.INSUFFICIENT_EVIDENCE || kind == CvChatAnswerKind.OUT_OF_SCOPE) {
            var localized = CvChatControlledText.resolve(kind, true, answer);
            return new CvChatComparisonResponse(kind, localized.text(), options, citations, localized.language());
        }
        return new CvChatComparisonResponse(kind, answer, options, citations);
    }

    private String removeTrailingControlLine(String answer, String controlToken) {
        int lastLineBreak = Math.max(answer.lastIndexOf('\n'), answer.lastIndexOf('\r'));
        if (lastLineBreak < 0 || !answer.substring(lastLineBreak + 1).trim().equals(controlToken)) {
            return answer;
        }
        return answer.substring(0, lastLineBreak).trim();
    }
}
