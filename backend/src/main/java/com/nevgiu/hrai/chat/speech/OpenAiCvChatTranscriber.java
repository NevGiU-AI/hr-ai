package com.nevgiu.hrai.chat.speech;

import com.nevgiu.hrai.chat.CvChatException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@ConditionalOnProperty(name = "app.cv-chat.transcription.enabled", havingValue = "true")
class OpenAiCvChatTranscriber {
    private final RestClient client;

    OpenAiCvChatTranscriber(@Value("${spring.ai.openai.api-key}") String apiKey) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout(15_000);
        client = RestClient.builder()
                .requestFactory(factory)
                .baseUrl("https://api.openai.com")
                .defaultHeaders(headers -> headers.setBearerAuth(apiKey))
                .build();
    }

    String transcribe(byte[] audio) {
        // Use a fixed filename and send only validated audio, never the active candidate or chat scope.
        var parts = new MultipartBodyBuilder();
        parts.part("file", new ByteArrayResource(audio))
                .filename("recording.wav").contentType(MediaType.parseMediaType("audio/wav"));
        parts.part("model", "gpt-4o-mini-transcribe");
        parts.part("response_format", "json");
        ProviderTranscript result;
        try {
            result = client.post().uri("/v1/audio/transcriptions")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(parts.build()).retrieve().body(ProviderTranscript.class);
        } catch (RestClientException exception) {
            // Provider errors can contain request details. Do not expose or log the raw response.
            throw new CvChatException(HttpStatus.BAD_GATEWAY, "Transcription is temporarily unavailable.");
        }
        if (result == null || result.text() == null || result.text().isBlank()) {
            throw new CvChatException(HttpStatus.UNPROCESSABLE_ENTITY, "No speech was transcribed.");
        }
        String text = result.text().strip();
        if (text.length() > 2_000) {
            throw new CvChatException(HttpStatus.UNPROCESSABLE_ENTITY, "Transcript exceeds the chat draft limit.");
        }
        return text;
    }

    record ProviderTranscript(String text) {}
}
