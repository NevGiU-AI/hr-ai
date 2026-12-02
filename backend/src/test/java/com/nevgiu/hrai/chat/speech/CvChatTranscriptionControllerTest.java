package com.nevgiu.hrai.chat.speech;

import com.nevgiu.hrai.chat.CvChatException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CvChatTranscriptionControllerTest {
    private final OpenAiCvChatTranscriber provider = mock(OpenAiCvChatTranscriber.class);
    private final CvChatAudioDecoder decoder = mock(CvChatAudioDecoder.class);
    private final CvChatTranscriptionController controller = new CvChatTranscriptionController(provider, decoder);

    @Test
    void returnsNonCacheableText() throws Exception {
        byte[] audio = {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 0};
        byte[] wav = {1, 2, 3};
        when(decoder.decode(audio)).thenReturn(wav);
        when(provider.transcribe(wav)).thenReturn("Example draft");
        var response = controller.transcribe(request(audio));
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo(new CvChatTranscriptionController.Transcript("Example draft"));
    }

    @Test
    void rejectsOversizedInputBeforeCallingProvider() {
        assertRejected(new byte[CvChatTranscriptionController.MAX_AUDIO_BYTES + 1], 413);
    }

    @Test
    void rejectsInvalidInputBeforeCallingProvider() {
        assertRejected(new byte[]{1, 2, 3, 4, 5}, 400);
    }

    @Test
    void doesNotCallProviderWhenDecoderRejectsRecording() {
        byte[] audio = {0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 0};
        when(decoder.decode(audio)).thenThrow(new CvChatException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Recording exceeds 30 seconds."));
        assertRejected(audio, 400);
    }

    private void assertRejected(byte[] audio, int status) {
        assertThatThrownBy(() -> controller.transcribe(request(audio)))
                .isInstanceOfSatisfying(CvChatException.class, error ->
                        assertThat(error.status().value()).isEqualTo(status));
        verifyNoInteractions(provider);
    }

    private MockHttpServletRequest request(byte[] audio) {
        var request = new MockHttpServletRequest();
        request.setContent(audio);
        return request;
    }
}
