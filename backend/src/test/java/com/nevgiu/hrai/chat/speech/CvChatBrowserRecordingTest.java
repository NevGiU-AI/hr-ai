package com.nevgiu.hrai.chat.speech;

import com.nevgiu.hrai.chat.CvChatException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/** Opt-in test using synthetic MediaRecorder output and a real local ffmpeg process. */
@EnabledIfSystemProperty(named = "cvChatBrowserRecordingDir", matches = ".+")
class CvChatBrowserRecordingTest {
    private final OpenAiCvChatTranscriber provider = mock(OpenAiCvChatTranscriber.class);
    private final CvChatTranscriptionController controller =
            new CvChatTranscriptionController(provider, new CvChatAudioDecoder());

    @Test
    void decodesShortBrowserRecordingWithoutCallingOpenAi() throws Exception {
        when(provider.transcribe(argThat(wav -> wav != null && wav.length > 44
                && wav[0] == 'R' && wav[1] == 'I' && wav[2] == 'F' && wav[3] == 'F')))
                .thenReturn("Synthetic draft");

        assertThat(controller.transcribe(recording("synthetic-2s.webm")).getBody())
                .isEqualTo(new CvChatTranscriptionController.Transcript("Synthetic draft"));
    }

    @Test
    void rejectsLongBrowserRecordingBeforeProvider() throws Exception {
        var request = recording("synthetic-32s.webm");
        assertThatThrownBy(() -> controller.transcribe(request))
                .isInstanceOfSatisfying(CvChatException.class, error -> {
                    assertThat(error.status().value()).isEqualTo(400);
                    assertThat(error).hasMessage("Recording exceeds 30 seconds.");
                });
        verifyNoInteractions(provider);
    }

    private MockHttpServletRequest recording(String filename) throws Exception {
        var request = new MockHttpServletRequest();
        request.setContentType("audio/webm");
        request.setContent(Files.readAllBytes(Path.of(System.getProperty("cvChatBrowserRecordingDir"), filename)));
        return request;
    }
}
