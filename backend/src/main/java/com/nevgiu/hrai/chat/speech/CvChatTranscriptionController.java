package com.nevgiu.hrai.chat.speech;

import com.nevgiu.hrai.web.ApiError;
import com.nevgiu.hrai.web.SecurityError;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import com.nevgiu.hrai.chat.CvChatException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.concurrent.Semaphore;

/**
 * Converts a standalone browser recording into editable draft text. The backend validates and decodes
 * the recording before sending audio to the transcription provider. It neither reads nor writes a chat
 * conversation; submitting the draft requires a separate chat request.
 */
@RestController
@ConditionalOnProperty(name = "app.cv-chat.transcription.enabled", havingValue = "true")
@Tag(name = "CV chat speech")
@SecurityRequirement(name = "sessionCookie")
public class CvChatTranscriptionController {
    static final int MAX_AUDIO_BYTES = 512 * 1024;
    private final Semaphore inFlight = new Semaphore(2);
    private final OpenAiCvChatTranscriber transcriber;
    private final CvChatAudioDecoder decoder;

    CvChatTranscriptionController(OpenAiCvChatTranscriber transcriber, CvChatAudioDecoder decoder) {
        this.transcriber = transcriber;
        this.decoder = decoder;
    }

    @PostMapping(path = "/api/chat/transcription", consumes = "audio/webm")
    @Operation(summary = "Transcribe a microphone recording into an editable draft",
            description = "Available only when transcription is enabled, for ADMIN, RECRUITER, or REVIEWER. Send raw WebM audio (not multipart), up to 512 KiB and 30 decoded seconds. The backend sends decoded audio to OpenAI without attaching chat scope; it does not submit a chat message.",
            parameters = @Parameter(name = "X-XSRF-TOKEN", in = ParameterIn.HEADER, required = true),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "audio/webm", schema = @Schema(type = "string", format = "binary"))))
    @ApiResponse(responseCode = "200", description = "Editable draft text", useReturnTypeSchema = true,
            headers = @Header(name = "Cache-Control", description = "no-store", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = "Invalid recording or longer than 30 seconds",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Authentication required",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "403", description = "Access denied or invalid CSRF token",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = SecurityError.class)))
    @ApiResponse(responseCode = "413", description = "Recording exceeds 512 KiB",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "415", description = "Expected audio/webm")
    @ApiResponse(responseCode = "422", description = "No speech or draft exceeds 2,000 characters",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "429", description = "Transcription capacity is busy",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "502", description = "Transcription provider unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "503", description = "Recording validation unavailable",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiError.class)))
    ResponseEntity<Transcript> transcribe(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_AUDIO_BYTES) {
            throw tooLarge();
        }
        // Acquire before reading the body so saturated instances reject work before buffering or decoding it.
        if (!inFlight.tryAcquire()) {
            throw new CvChatException(HttpStatus.TOO_MANY_REQUESTS, "Transcription is busy. Try again.");
        }
        try {
            // Read a bounded raw request rather than letting a multipart resolver spool audio to disk.
            byte[] audio = request.getInputStream().readNBytes(MAX_AUDIO_BYTES + 1);
            if (audio.length > MAX_AUDIO_BYTES) {
                throw tooLarge();
            }
            if (audio.length <= 4 || audio[0] != 0x1a || audio[1] != 0x45
                    || audio[2] != (byte) 0xdf || audio[3] != (byte) 0xa3) {
                throw new CvChatException(HttpStatus.BAD_REQUEST, "A WebM recording is required.");
            }
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(new Transcript(transcriber.transcribe(decoder.decode(audio))));
        } finally {
            inFlight.release();
        }
    }

    private CvChatException tooLarge() {
        return new CvChatException(HttpStatus.PAYLOAD_TOO_LARGE, "Recording exceeds the upload limit.");
    }

    record Transcript(String text) {}
}
