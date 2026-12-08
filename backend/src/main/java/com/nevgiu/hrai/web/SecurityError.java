package com.nevgiu.hrai.web;

import io.swagger.v3.oas.annotations.media.Schema;

/** OpenAPI shape for security-filter and login errors; those writers do not use ApiError. */
@Schema(description = "Short error returned by the security filters or rejected sign-in.")
public record SecurityError(int status, String message) {}
