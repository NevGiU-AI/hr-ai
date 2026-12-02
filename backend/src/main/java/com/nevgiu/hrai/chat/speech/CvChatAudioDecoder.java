package com.nevgiu.hrai.chat.speech;

import com.nevgiu.hrai.chat.CvChatException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Decode the selected audio track and forward only the samples whose duration we checked. */
@Component
@ConditionalOnProperty(name = "app.cv-chat.transcription.enabled", havingValue = "true")
class CvChatAudioDecoder {
    private static final int SAMPLE_RATE = 16_000;
    private static final int MAX_BYTES = 30 * SAMPLE_RATE * Short.BYTES;

    byte[] decode(byte[] audio) {
        // Measure decoded samples rather than trusting duration metadata in a browser WebM.
        // The extra sample detects overflow; audio longer than the limit is rejected, not truncated.
        Process decoder;
        try {
            decoder = new ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-xerror",
                    "-protocol_whitelist", "pipe", "-threads", "1", "-f", "matroska", "-i", "pipe:0",
                    "-map", "0:a:0", "-vn", "-sn", "-dn", "-filter_threads", "1",
                    "-af", "aresample=16000,atrim=end_sample=480001",
                    "-ac", "1", "-c:a", "pcm_s16le", "-f", "s16le", "pipe:1")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException exception) {
            throw unavailable();
        }

        // Drain stdout while supplying stdin so neither pipe can block the other.
        var input = new FutureTask<Void>(() -> {
            try (var pipe = decoder.getOutputStream()) {
                pipe.write(audio);
            }
            return null;
        });
        var output = new FutureTask<>(() -> {
            try (var pipe = decoder.getInputStream()) {
                return pipe.readNBytes(MAX_BYTES + Short.BYTES);
            }
        });
        Thread.startVirtualThread(input);
        Thread.startVirtualThread(output);
        try {
            byte[] pcm = output.get(5, TimeUnit.SECONDS);
            if (pcm.length > MAX_BYTES) {
                throw new CvChatException(HttpStatus.BAD_REQUEST, "Recording exceeds 30 seconds.");
            }
            if (!decoder.waitFor(1, TimeUnit.SECONDS)) {
                throw unavailable();
            }
            if (decoder.exitValue() != 0 || pcm.length == 0 || pcm.length % Short.BYTES != 0) {
                throw invalid();
            }
            input.get(1, TimeUnit.SECONDS);
            return wav(pcm);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (TimeoutException exception) {
            throw unavailable();
        } catch (ExecutionException exception) {
            throw invalid();
        } finally {
            decoder.destroyForcibly();
            input.cancel(true);
            output.cancel(true);
        }
    }

    private byte[] wav(byte[] pcm) {
        // A fixed PCM WAV header describes exactly the verified samples sent to the provider.
        return ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + pcm.length)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(SAMPLE_RATE)
                .putInt(SAMPLE_RATE * Short.BYTES).putShort((short) Short.BYTES).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(pcm.length).put(pcm).array();
    }

    private CvChatException invalid() {
        return new CvChatException(HttpStatus.BAD_REQUEST, "Recording could not be decoded.");
    }

    private CvChatException unavailable() {
        return new CvChatException(HttpStatus.SERVICE_UNAVAILABLE, "Recording validation is temporarily unavailable.");
    }
}
