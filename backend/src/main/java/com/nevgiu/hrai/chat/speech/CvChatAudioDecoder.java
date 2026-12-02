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

        // Data flow: browser WebM bytes -> FFmpeg stdin -> decoded PCM on FFmpeg stdout -> Java WAV bytes.
        // Process stream names are from Java's point of view: Java writes to its output stream
        // (FFmpeg's stdin, pipe:0) and reads from its input stream (FFmpeg's stdout, pipe:1).
        // stderr is discarded separately so diagnostics cannot block the process or mix with PCM.
        var input = new FutureTask<Void>(() -> {
            try (var pipe = decoder.getOutputStream()) {
                pipe.write(audio);
                // Closing this writer signals EOF so FFmpeg knows it has the complete recording.
            }
            return null;
        });
        var output = new FutureTask<>(() -> {
            try (var pipe = decoder.getInputStream()) {
                // readNBytes stops at EOF or the byte limit. One 16-bit sample costs two bytes;
                // reading one extra sample lets us distinguish exactly 30 seconds from an overflow.
                return pipe.readNBytes(MAX_BYTES + Short.BYTES);
            }
        });
        // Both pipes have finite buffers. If Java tries to finish writing before reading,
        // FFmpeg can block on full stdout and stop draining stdin, leaving Java blocked too.
        // Use separate virtual threads for the blocking I/O; FutureTask exposes each result or error.
        Thread.startVirtualThread(input);
        Thread.startVirtualThread(output);
        try {
            byte[] pcm = output.get(5, TimeUnit.SECONDS);
            if (pcm.length > MAX_BYTES) {
                throw new CvChatException(HttpStatus.BAD_REQUEST, "Recording exceeds 30 seconds.");
            }
            // Receiving bytes alone doesn't prove the decode succeeded: FFmpeg may emit some
            // samples and then fail. Verify the process exit code before accepting those bytes.
            if (!decoder.waitFor(1, TimeUnit.SECONDS)) {
                throw unavailable();
            }
            if (decoder.exitValue() != 0 || pcm.length == 0 || pcm.length % Short.BYTES != 0) {
                throw invalid();
            }
            // The writer returns no data; get() surfaces write failures such as a broken pipe.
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
            // A timed-out get() doesn't stop the child or its I/O. Terminate FFmpeg first so its
            // pipes can unblock, then cancel any tasks still pending. This also runs on early rejection.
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
