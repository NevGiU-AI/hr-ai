package com.nevgiu.hrai.chat.speech;

import org.junit.jupiter.api.Test;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = CvChatTranscriptionController.class,
        properties = {"APP_OPENAPI_ENABLED=true", "app.cv-chat.transcription.enabled=true"})
@AutoConfigureMockMvc(addFilters = false)
@ContextConfiguration(classes = CvChatTranscriptionController.class)
@ImportAutoConfiguration({SpringDocConfiguration.class, SpringDocConfigProperties.class, SpringDocWebMvcConfiguration.class})
class CvChatSpeechOpenApiTest {
    @Autowired MockMvc mvc;
    @MockitoBean OpenAiCvChatTranscriber transcriber;
    @MockitoBean CvChatAudioDecoder decoder;

    @Test
    void documentsRawWebmWithoutDecodingOrTranscribing() throws Exception {
        String post = "$.paths['/api/chat/transcription'].post";
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(post + ".requestBody.required").value(true))
                .andExpect(jsonPath(post + ".requestBody.content['audio/webm'].schema.format").value("binary"))
                .andExpect(jsonPath(post + ".responses['200'].headers['Cache-Control']").exists())
                .andExpect(jsonPath(post + ".responses['413']").exists())
                .andExpect(jsonPath(post + ".responses['429']").exists());
        verifyNoInteractions(decoder, transcriber);
    }
}
