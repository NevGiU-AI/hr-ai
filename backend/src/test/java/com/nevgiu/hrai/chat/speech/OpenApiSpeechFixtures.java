package com.nevgiu.hrai.chat.speech;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import static org.mockito.Mockito.mock;

/** Enables documentation of the optional speech route without FFmpeg or an OpenAI key. */
@TestConfiguration(proxyBeanMethods = false)
public class OpenApiSpeechFixtures {
    @Bean
    CvChatAudioDecoder audioDecoder() {
        return mock(CvChatAudioDecoder.class);
    }

    @Bean
    OpenAiCvChatTranscriber audioTranscriber() {
        return mock(OpenAiCvChatTranscriber.class);
    }
}
