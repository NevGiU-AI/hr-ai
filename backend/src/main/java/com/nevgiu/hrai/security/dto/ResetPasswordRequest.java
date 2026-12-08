package com.nevgiu.hrai.security.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
        @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, format = "password")
        @NotBlank @Size(min = 12, max = 128) String newPassword) {}
