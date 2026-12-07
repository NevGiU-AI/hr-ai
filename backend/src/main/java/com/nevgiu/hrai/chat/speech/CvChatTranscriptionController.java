package com.nevgiu.hrai.chat.speech;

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
