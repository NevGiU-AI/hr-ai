package com.nevgiu.hrai.job;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.JacksonException;
import com.nevgiu.hrai.job.dto.ApproveJobRequest;
import com.nevgiu.hrai.job.dto.GeneratedJobOffer;
import com.nevgiu.hrai.job.dto.JobGenerationRequest;
import com.nevgiu.hrai.job.dto.JobGenerationResponse;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;


@Service
public class JobGenerationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(JobGenerationService.class);

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final JobRepository jobRepository;

    public JobGenerationService(ChatClient chatClient, ObjectMapper objectMapper, JobRepository jobRepository) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.jobRepository = jobRepository;
    }

    /**
     * Calls the LLM to generate a job offer draft.
     * NOTE: This NO LONGER saves the job. It only returns the draft.
     */
    public JobGenerationResponse generateJobOffer(JobGenerationRequest request) {
        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(request);

        String modelResponse;
        try {
            modelResponse = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (RuntimeException providerFailure) {
            // Provider exceptions can contain request or credential details; expose only a stable domain error.
            LOGGER.warn("AI job generation provider call failed failureType={}",
                    providerFailure.getClass().getSimpleName());
            throw new JobGenerationException(HttpStatus.BAD_GATEWAY,
                    "AI job generation service is temporarily unavailable. "
                            + "Please contact an administrator or try again later");
        }

        return parseModelResponse(modelResponse);
    }

    /**
     * Approves a (possibly edited) job offer and persists it as Job.
     */
    /**
     * Persists the recruiter-reviewed offer in the authenticated organization. Generation produces a draft;
     * approval is the step that creates the job record used by evaluation and the dashboard.
     */
    public Job approveJob(ApproveJobRequest request, String organizationId) {
        GeneratedJobOffer offer = request.finalJobOffer();
        JobGenerationRequest original = request.originalRequest();

        return saveJob(offer, original, organizationId);
    }

    String buildUserPrompt(JobGenerationRequest request) {
        return String.format(
                "Brief description: %s%nDepartment: %s%nLocation: %s%nEmployment type: %s%nSalary range: %s%nTone: %s%n",
                request.briefDescription(),
                orNA(request.department()),
                orNA(request.location()),
                orNA(request.employmentType()),
                orNA(request.salaryRange()),
                orNA(request.tone())
        );
    }

    String buildSystemPrompt() {
        return "You are an AI assistant that generates inclusive, well-structured job offers.\n"
                + "Rules:\n"
                + "- Use clear, professional, bias-free language.\n"
                + "- Avoid age-related or gendered terms (e.g., \"young\", \"rockstar\", \"ninja\").\n"
                + "- Adapt tone according to the provided tone parameter (formal, friendly, inclusive).\n"
                + "- Do NOT invent specific salary numbers or benefits if not provided. If missing, mark them as \"missing\".\n"
                + "\n"
                + "You must return a SINGLE JSON object with the following structure:\n"
                + "{\n"
                + "  \"jobOffer\": {\n"
                + "    \"inferredTitle\": \"...\",\n"
                + "    \"level\": \"...\",\n"
                + "    \"summary\": \"...\",\n"
                + "    \"responsibilities\": [\"...\", \"...\"],\n"
                + "    \"requiredQualifications\": [\"...\", \"...\"],\n"
                + "    \"preferredQualifications\": [\"...\", \"...\"],\n"
                + "    \"softSkills\": [\"...\", \"...\"],\n"
                + "    \"benefits\": [\"...\", \"...\"],\n"
                + "    \"employmentType\": \"...\",\n"
                + "    \"location\": \"...\",\n"
                + "    \"salaryRange\": \"...\",\n"
                + "    \"tone\": \"...\"\n"
                + "  },\n"
                + "  \"missingInfo\": [\"salaryRange\", \"location\"],\n"
                + "  \"suggestions\": [\"...\" ]\n"
                + "}\n"
                + "- \"missingInfo\" must list fields that are missing or ambiguous (e.g., salaryRange, location).\n"
                + "- \"suggestions\" should include short tips to improve the job offer, especially for inclusivity & clarity.";
    }

    JobGenerationResponse parseModelResponse(String json) {
        try {
            return objectMapper.readValue(json, JobGenerationResponse.class);
        } catch (JacksonException e) {
            throw new JobGenerationException(HttpStatus.BAD_GATEWAY,
                    "AI job generation returned an invalid response");
        }
    }

    private Job saveJob(GeneratedJobOffer offer, JobGenerationRequest request, String organizationId) {
        Job job = new Job();
        job.setOrganizationId(organizationId);
        job.setTitle(offer.inferredTitle());
        job.setLevel(offer.level());
        job.setSummary(offer.summary());
        job.setLocation(offer.location());
        job.setEmploymentType(offer.employmentType());
        job.setSalaryRange(offer.salaryRange());
        job.setDepartment(request.department());
        job.setTone(offer.tone());

        job.setResponsibilities(String.join("\n", offer.responsibilities()));
        job.setRequiredQualifications(String.join("\n", offer.requiredQualifications()));
        job.setPreferredQualifications(String.join("\n", offer.preferredQualifications()));
        job.setSoftSkills(String.join("\n", offer.softSkills()));
        job.setBenefits(String.join("\n", offer.benefits()));

        return jobRepository.save(job);
    }

    private String orNA(String value) {
        return (value == null || value.isBlank()) ? "N/A" : value;
    }
}
