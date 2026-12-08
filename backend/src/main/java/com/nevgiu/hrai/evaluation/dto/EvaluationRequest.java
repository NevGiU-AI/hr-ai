package com.nevgiu.hrai.evaluation.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record EvaluationRequest(
        @NotNull Long candidateId,
        @NotNull Long jobId,
        @Schema(description = "Optional; omit to use server defaults. Supplied weights must be finite, nonnegative, and sum to 1.")
        @Valid EvaluationWeights weights
) {}
