package com.nevgiu.hrai.evaluation;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;
import com.nevgiu.hrai.candidate.Candidate;
import com.nevgiu.hrai.candidate.CandidateRepository;
import com.nevgiu.hrai.evaluation.dto.AiEvaluationResult;
import com.nevgiu.hrai.evaluation.dto.CandidateEvaluationDto;
import com.nevgiu.hrai.evaluation.dto.EvaluationRequest;
import com.nevgiu.hrai.evaluation.dto.EvaluationResponse;
import com.nevgiu.hrai.evaluation.dto.EvaluationWeights;
import com.nevgiu.hrai.job.Job;
import com.nevgiu.hrai.job.JobRepository;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;

@Service
public class CvEvaluationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(CvEvaluationService.class);

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final CandidateEvaluationRepository evaluationRepository;

    public CvEvaluationService(
            ChatClient chatClient,
            ObjectMapper objectMapper,
            CandidateRepository candidateRepository,
            JobRepository jobRepository,
            CandidateEvaluationRepository evaluationRepository
    ) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.evaluationRepository = evaluationRepository;
    }

    /**
     * Evaluates a candidate against a stored job after resolving both within the same organization.
     * The model supplies component scores and an explanation; the server validates the scores and
     * weights and computes the composite before saving. A successful rerun appends a row rather
     * than replacing or invalidating previous rows for the pair.
     */
    public EvaluationResponse evaluateCandidate(EvaluationRequest request, String organizationId) {
        Candidate candidate = candidateRepository.findByIdAndOrganizationId(request.candidateId(), organizationId)
                .orElseThrow(() -> new EvaluationException(HttpStatus.NOT_FOUND, "Candidate not found"));
        Job job = jobRepository.findByIdAndOrganizationId(request.jobId(), organizationId)
                .orElseThrow(() -> new EvaluationException(HttpStatus.NOT_FOUND, "Job not found"));

        if (candidate.getCvText() == null || candidate.getCvText().isBlank()) {
            throw new EvaluationException(HttpStatus.UNPROCESSABLE_ENTITY, "Candidate has no extracted CV text");
        }

        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(job, candidate);

        String modelResponse;
        try {
            modelResponse = chatClient
                    .prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (RuntimeException providerFailure) {
            // Provider exceptions can contain request and credential details. Log only privacy-safe identifiers and the
            // exception type, then expose a stable API error instead of allowing a generic HTTP 500 response.
            LOGGER.warn("AI evaluation provider call failed for organizationId={} candidateId={} jobId={} failureType={}",
                    organizationId, candidate.getId(), job.getId(), providerFailure.getClass().getSimpleName());
            throw new EvaluationException(HttpStatus.BAD_GATEWAY,
                    "AI evaluation service is temporarily unavailable. Please contact an administrator or try again later");
        }

        AiEvaluationResult aiResult = parseModelResponse(modelResponse);

        EvaluationWeights weights = (request.weights() != null)
                ? request.weights()
                : defaultWeights();

        validateScores(aiResult.scores());
        validateWeights(weights);

        int overall = computeComposite(aiResult.scores(), weights);

        CandidateEvaluation entity = new CandidateEvaluation();
        entity.setOrganizationId(organizationId);
        entity.setCandidate(candidate);
        entity.setJob(job);
        entity.setSkillsMatchScore(aiResult.scores().skillsMatchScore());
        entity.setExperienceRelevanceScore(aiResult.scores().experienceRelevanceScore());
        entity.setEducationFitScore(aiResult.scores().educationFitScore());
        entity.setAchievementImpactScore(aiResult.scores().achievementImpactScore());
        entity.setKeywordDensityScore(aiResult.scores().keywordDensityScore());
        entity.setEmploymentGapScore(aiResult.scores().employmentGapScore());
        entity.setReadabilityScore(aiResult.scores().readabilityScore());
        entity.setAiConfidenceScore(aiResult.scores().aiConfidenceScore());
        entity.setOverallFitScore(overall);
        entity.setAiExplanation(aiResult.explanation());
        entity.setCreatedAt(Instant.now());

        evaluationRepository.save(entity);

        CandidateEvaluationDto dto = mapToDto(entity);

        return new EvaluationResponse(dto, entity.getAiExplanation());
    }

    String buildUserPrompt(Job job, Candidate candidate) {
        String jobText = job.getSummary() != null ? job.getSummary() : "";
        if (job.getResponsibilities() != null) {
            jobText += "\nResponsibilities:\n" + job.getResponsibilities();
        }
        if (job.getRequiredQualifications() != null) {
            jobText += "\nRequired qualifications:\n" + job.getRequiredQualifications();
        }

        return String.format(
                "JOB DESCRIPTION:%n%s%n%nCV:%n%s%n",
                jobText,
                candidate.getCvText()
        );
    }

    String buildSystemPrompt() {
        return ""
                + "You are an AI assistant that scores candidates for a job based purely on their CV and the job description.\n"
                + "Return an objective evaluation using exactly these metrics:\n"
                + "1. Skills Match Score: 0–100. Percentage overlap of required vs present skills (semantic matches allowed).\n"
                + "2. Experience Relevance Score: 0–10. Relevance of roles/industry, weighted by recency.\n"
                + "3. Education Fit Score: 0–10. Degree level and field + relevant certifications.\n"
                + "4. Achievement Impact Score: 0–10. Presence of quantified, impactful achievements.\n"
                + "5. Keyword Density Score: 0–100. Reasonable presence of job-specific terms without obvious keyword stuffing.\n"
                + "6. Employment Gap Score: 0–10 (10 = no gaps). Penalize unexplained gaps > 6 months.\n"
                + "7. Readability and Structure Score: 0–10. Clarity, structure, reasonable length.\n"
                + "8. Overall AI Confidence Score: 0–100. Confidence that the CV was parsed correctly.\n"
                + "Avoid any demographic or diversity-based scoring.\n"
                + "Return ONLY a single JSON object like:\n"
                + "{\n"
                + "  \"scores\": {\n"
                + "    \"skillsMatchScore\": 0,\n"
                + "    \"experienceRelevanceScore\": 0,\n"
                + "    \"educationFitScore\": 0,\n"
                + "    \"achievementImpactScore\": 0,\n"
                + "    \"keywordDensityScore\": 0,\n"
                + "    \"employmentGapScore\": 0,\n"
                + "    \"readabilityScore\": 0,\n"
                + "    \"aiConfidenceScore\": 0\n"
                + "  },\n"
                + "  \"explanation\": \"...\"\n"
                + "}\n";
    }

    AiEvaluationResult parseModelResponse(String json) {
        try {
            return objectMapper.readValue(json, AiEvaluationResult.class);
        } catch (JacksonException e) {
            throw new EvaluationException(HttpStatus.BAD_GATEWAY, "AI evaluation returned an invalid response");
        }
    }

    EvaluationWeights defaultWeights() {
        // Example: 40% skills/experience, 30% edu/achievements, 30% quality/risk
        return new EvaluationWeights(
                0.25, // skills
                0.15, // experience
                0.15, // education
                0.15, // achievement
                0.10, // keyword density
                0.10, // gap
                0.05, // readability
                0.05  // confidence
        );
    }

    int computeComposite(AiEvaluationResult.Scores s, EvaluationWeights w) {
        validateScores(s);
        validateWeights(w);
        double skills = normalize100(s.skillsMatchScore()) * w.skillsWeight();
        double exp = normalize10(s.experienceRelevanceScore()) * w.experienceWeight();
        double edu = normalize10(s.educationFitScore()) * w.educationWeight();
        double ach = normalize10(s.achievementImpactScore()) * w.achievementWeight();
        double kw = normalize100(s.keywordDensityScore()) * w.qualityWeight();
        double gap = normalize10(s.employmentGapScore()) * w.gapWeight();
        double read = normalize10(s.readabilityScore()) * w.readabilityWeight();
        double conf = normalize100(s.aiConfidenceScore()) * w.confidenceWeight();

        double totalWeight = w.skillsWeight() + w.experienceWeight() + w.educationWeight()
                + w.achievementWeight() + w.qualityWeight() + w.gapWeight()
                + w.readabilityWeight() + w.confidenceWeight();

        double overall = (skills + exp + edu + ach + kw + gap + read + conf) / totalWeight;
        return (int) Math.round(overall);
    }

    void validateScores(AiEvaluationResult.Scores scores) {
        if (scores == null
                || !between(scores.skillsMatchScore(), 0, 100)
                || !between(scores.experienceRelevanceScore(), 0, 10)
                || !between(scores.educationFitScore(), 0, 10)
                || !between(scores.achievementImpactScore(), 0, 10)
                || !between(scores.keywordDensityScore(), 0, 100)
                || !between(scores.employmentGapScore(), 0, 10)
                || !between(scores.readabilityScore(), 0, 10)
                || !between(scores.aiConfidenceScore(), 0, 100)) {
            throw new EvaluationException(HttpStatus.BAD_GATEWAY, "AI evaluation returned scores outside the allowed ranges");
        }
    }

    void validateWeights(EvaluationWeights weights) {
        double[] values = {
                weights.skillsWeight(), weights.experienceWeight(), weights.educationWeight(),
                weights.achievementWeight(), weights.qualityWeight(), weights.gapWeight(),
                weights.readabilityWeight(), weights.confidenceWeight()
        };
        double total = 0;
        for (double value : values) {
            if (!Double.isFinite(value) || value < 0) {
                throw new EvaluationException(HttpStatus.BAD_REQUEST, "Evaluation weights must be finite and non-negative");
            }
            total += value;
        }
        if (Math.abs(total - 1.0) > 0.000001) {
            throw new EvaluationException(HttpStatus.BAD_REQUEST, "Evaluation weights must total 1.0");
        }
    }

    private boolean between(int value, int minimum, int maximum) {
        return value >= minimum && value <= maximum;
    }

    double normalize10(int x) {
        return (x / 10.0) * 100.0;
    }

    double normalize100(int x) {
        return x;
    }

    CandidateEvaluationDto mapToDto(CandidateEvaluation e) {
        return new CandidateEvaluationDto(
                e.getId(),
                e.getCandidate().getId(),
                e.getJob().getId(),
                e.getSkillsMatchScore(),
                e.getExperienceRelevanceScore(),
                e.getEducationFitScore(),
                e.getAchievementImpactScore(),
                e.getKeywordDensityScore(),
                e.getEmploymentGapScore(),
                e.getReadabilityScore(),
                e.getAiConfidenceScore(),
                e.getOverallFitScore(),
                e.getAiExplanation(),
                e.getCreatedAt()
        );
    }
}
