import { Component, EventEmitter, Input, OnDestroy, Output, signal } from '@angular/core';
import { Observable, Subscription, take } from 'rxjs';

type CaptureState = 'idle' | 'requesting' | 'recording' | 'transcribing';
const MAX_AUDIO_BYTES = 512 * 1024;

/** Voice input only. Producing a transcript never submits a chat message. */
@Component({
  selector: 'app-cv-chat-microphone',
  standalone: true,
  template: `
    <div class="d-flex flex-wrap gap-2 my-2" role="group" aria-label="Microphone controls">
      @if (state() === 'idle') {
        <button type="button" class="btn btn-outline-secondary" (click)="start()">Start recording</button>
      } @else {
        @if (state() === 'recording') {
          <button type="button" class="btn btn-outline-secondary" (click)="stop()">Stop recording</button>
        }
        <button type="button" class="btn btn-outline-secondary" (click)="cancel()">Cancel recording</button>
      }
    </div>
    @if (transcribe) {
      <p class="mb-2">Stopping sends the recording to OpenAI to create an editable draft.</p>
    } @else if (!status()) {
      <p class="mb-2">Microphone preview: audio is discarded and no transcript is created.</p>
    }
    <p class="mb-2" role="status">{{ status() }}</p>
  `,
})
export class CvChatMicrophoneComponent implements OnDestroy {
  @Input() transcribe?: (audio: Blob) => Observable<{ text: string }>;
  @Output() readonly transcript = new EventEmitter<string>();
  readonly state = signal<CaptureState>('idle');
  readonly status = signal('');

  private attempt = 0;
  private stream?: MediaStream;
  private recorder?: MediaRecorder;
  private timeout?: ReturnType<typeof setTimeout>;
  private upload?: Subscription;

  async start(): Promise<void> {
    if (this.state() !== 'idle') return;
    if (!globalThis.navigator?.mediaDevices?.getUserMedia || typeof MediaRecorder !== 'function') {
      this.status.set('Recording is unavailable in this browser or connection.');
      return;
    }

    const attempt = ++this.attempt;
    this.state.set('requesting');
    this.status.set('Waiting for microphone permission.');
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      // The browser permission prompt cannot be aborted; a late grant must not reopen capture.
      if (attempt !== this.attempt) {
        stream.getTracks().forEach(track => track.stop());
        return;
      }
      this.stream = stream;
      const recorder = this.transcribe
        ? new MediaRecorder(stream, { mimeType: 'audio/webm', audioBitsPerSecond: 64_000 })
        : new MediaRecorder(stream);
      this.recorder = recorder;
      const chunks: Blob[] = [];
      let bytes = 0;
      if (this.transcribe) {
        recorder.ondataavailable = ({ data }) => {
          bytes += data.size;
          if (bytes > MAX_AUDIO_BYTES) {
            this.finish('Recording exceeded the upload limit. Try a shorter recording.');
          } else if (data.size) {
            chunks.push(data);
          }
        };
      }
      recorder.onerror = () => this.finish('Recording failed. Try again.');
      // MediaRecorder delivers its final audio chunk asynchronously before the stop event.
      // Only explicit Stop enters the transcribing state; teardown and time-limit expiry discard audio.
      recorder.onstop = () => {
        if (this.state() === 'transcribing' && this.transcribe && bytes > 0) {
          this.uploadRecording(new Blob(chunks, { type: 'audio/webm' }));
        } else {
          this.finish('Recording ended. Audio was discarded.');
        }
      };
      recorder.start();
      this.state.set('recording');
      this.status.set(this.transcribe ? 'Recording.' : 'Recording. Audio will be discarded when recording ends.');
      this.timeout = setTimeout(() => this.finish('Recording limit reached. Audio was discarded.'), 30_000);
    } catch (error) {
      if (attempt !== this.attempt) return;
      this.finish(error instanceof DOMException && error.name === 'NotAllowedError'
        ? 'Microphone access was denied. Allow access in browser settings or keep typing.'
        : 'Could not start recording. Check your microphone and try again.');
    }
  }

  stop(): void {
    if (this.transcribe && this.recorder?.state === 'recording') {
      this.state.set('transcribing');
      this.status.set('Transcribing recording…');
      clearTimeout(this.timeout);
      this.recorder.stop();
      this.releaseTracks();
    } else {
      this.finish('Recording stopped. Audio was discarded.');
    }
  }

  cancel(): void {
    this.finish('Recording cancelled.');
  }

  ngOnDestroy(): void {
    this.release();
  }

  private finish(message: string): void {
    this.release();
    this.state.set('idle');
    this.status.set(message);
  }

  private uploadRecording(audio: Blob): void {
    if (!this.transcribe) return;
    this.upload = this.transcribe(audio).pipe(take(1)).subscribe({
      next: ({ text }) => {
        this.finish('Transcription complete. Review your draft before sending.');
        this.transcript.emit(text);
      },
      error: () => this.finish('Transcription failed. Try again or keep typing.'),
    });
  }

  private release(): void {
    ++this.attempt;
    clearTimeout(this.timeout);
    // Cancel local delivery of a pending result. The server may already have received the upload.
    this.upload?.unsubscribe();
    this.upload = undefined;
    const recorder = this.recorder;
    this.recorder = undefined;
    if (recorder) {
      recorder.onerror = null;
      recorder.onstop = null;
      recorder.ondataavailable = null;
      if (recorder.state !== 'inactive') recorder.stop();
    }
    this.releaseTracks();
  }

  private releaseTracks(): void {
    this.stream?.getTracks().forEach(track => track.stop());
    this.stream = undefined;
  }
}
