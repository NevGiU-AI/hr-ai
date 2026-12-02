import { Component, OnDestroy, signal } from '@angular/core';

type CaptureState = 'idle' | 'requesting' | 'recording';

/** Local capture preview only: no audio handler, upload, transcription, or chat submission. */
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
    <p class="mb-2" role="status">{{ status() }}</p>
  `,
})
export class CvChatMicrophoneComponent implements OnDestroy {
  readonly state = signal<CaptureState>('idle');
  readonly status = signal('Microphone preview: audio is discarded and no transcript is created.');

  private attempt = 0;
  private stream?: MediaStream;
  private recorder?: MediaRecorder;
  private timeout?: ReturnType<typeof setTimeout>;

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
      const recorder = new MediaRecorder(stream);
      this.recorder = recorder;
      recorder.onerror = () => this.finish('Recording failed. Try again.');
      recorder.onstop = () => this.finish('Recording ended. Audio was discarded.');
      recorder.start();
      this.state.set('recording');
      this.status.set('Recording. Audio will be discarded when recording ends.');
      this.timeout = setTimeout(() => this.finish('Recording limit reached. Audio was discarded.'), 30_000);
    } catch (error) {
      if (attempt !== this.attempt) return;
      this.finish(error instanceof DOMException && error.name === 'NotAllowedError'
        ? 'Microphone access was denied. Allow access in browser settings or keep typing.'
        : 'Could not start recording. Check your microphone and try again.');
    }
  }

  stop(): void {
    this.finish('Recording stopped. Audio was discarded.');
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

  private release(): void {
    ++this.attempt;
    clearTimeout(this.timeout);
    const recorder = this.recorder;
    this.recorder = undefined;
    if (recorder) {
      recorder.onerror = null;
      recorder.onstop = null;
      if (recorder.state !== 'inactive') recorder.stop();
    }
    this.stream?.getTracks().forEach(track => track.stop());
    this.stream = undefined;
  }
}
