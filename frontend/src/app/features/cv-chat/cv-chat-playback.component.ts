import { Component, Injectable, Input, OnDestroy, inject, signal } from '@angular/core';

/** One playback session per chat page; never use the browser's potentially remote default voice. */
@Injectable()
export class CvChatPlayback implements OnDestroy {
  readonly active = signal<SpeechSynthesisUtterance | null>(null);
  readonly voices = signal<SpeechSynthesisVoice[]>([]);
  readonly loadingVoices = signal(true);
  private readonly engine = window.speechSynthesis;
  private readonly voiceTimeout: ReturnType<typeof setTimeout>;

  constructor() {
    // The browser lists voices available on the recruiter's device, such as voices
    // provided by its operating system. getVoices() can return an empty list while the browser loads it.
    // Subscribe before the first read so we can refresh when enumeration finishes.
    this.engine?.addEventListener('voiceschanged', this.refreshVoices);
    // A browser with no voices may never emit voiceschanged. Recheck once after a short
    // grace period so the UI doesn't say "Loading" indefinitely.
    this.voiceTimeout = setTimeout(() => {
      this.refreshVoices();
      this.loadingVoices.set(false);
    }, 3_000);
    this.refreshVoices();
  }

  readonly refreshVoices = (): void => {
    const voices = this.engine?.getVoices() ?? [];
    this.voices.set(voices);
    if (voices.length) this.loadingVoices.set(false);
  };

  ngOnDestroy(): void {
    clearTimeout(this.voiceTimeout);
    this.engine?.removeEventListener('voiceschanged', this.refreshVoices);
  }

  stop(utterance: SpeechSynthesisUtterance | null): void {
    if (!utterance || this.active() !== utterance) return;
    this.active.set(null);
    utterance.onend = null;
    utterance.onerror = null;
    window.speechSynthesis.cancel();
    // Cancel clears the queue, but does not clear the browser's paused state.
    if (window.speechSynthesis.paused) window.speechSynthesis.resume();
  }
}

@Component({
  selector: 'app-cv-chat-playback',
  standalone: true,
  template: `
    <div class="d-flex flex-wrap align-items-center gap-2 my-2" role="group" aria-label="Answer playback">
      <button type="button" class="btn btn-sm btn-outline-secondary" (click)="play()" [disabled]="playing && !paused()">
        {{ playing && paused() ? 'Resume' : 'Play answer' }}
      </button>
      <button type="button" class="btn btn-sm btn-outline-secondary" (click)="pause()" [disabled]="!playing || paused()">
        Pause
      </button>
      <button type="button" class="btn btn-sm btn-outline-secondary" (click)="stop()" [disabled]="!playing">Stop</button>
      <label>Playback speed
        <select #speed [disabled]="playing" (change)="rate = +speed.value">
          <option value="0.75">0.75×</option>
          <option value="1" selected>1×</option>
          <option value="1.25">1.25×</option>
          <option value="1.5">1.5×</option>
        </select>
      </label>
    </div>
    <p role="status">{{ playbackStatus() }}</p>
  `,
})
export class CvChatPlaybackComponent implements OnDestroy {
  @Input({ required: true }) text = '';
  @Input() language?: string | null;
  readonly paused = signal(false);
  readonly status = signal('');
  private readonly waitingForVoices = signal(false);
  rate = 1;
  private readonly playback = inject(CvChatPlayback);
  private utterance: SpeechSynthesisUtterance | null = null;

  get playing(): boolean {
    return !!this.utterance && this.playback.active() === this.utterance;
  }

  play(): void {
    const engine = window.speechSynthesis;
    if (!engine || typeof SpeechSynthesisUtterance !== 'function') {
      this.status.set('Answer playback is unavailable in this browser.');
      return;
    }
    if (this.playing) {
      engine.resume();
      this.paused.set(false);
      return;
    }
    // Refresh on each click too: the list may be ready even if the notification hasn't arrived.
    this.playback.refreshVoices();
    const voice = this.matchingVoice();
    if (!voice) {
      this.waitingForVoices.set(this.playback.loadingVoices());
      this.status.set(this.waitingForVoices() ? '' : this.noMatchingVoice());
      return;
    }
    this.waitingForVoices.set(false);
    this.playback.stop(this.playback.active());
    const utterance = new SpeechSynthesisUtterance(this.text);
    utterance.voice = voice;
    utterance.lang = voice.lang;
    utterance.rate = this.rate;
    this.utterance = utterance;
    this.playback.active.set(utterance);
    this.paused.set(false);
    this.status.set('');
    utterance.onend = () => this.complete(utterance);
    utterance.onerror = () => this.complete(utterance, 'Playback failed. You can still read the answer.');
    try {
      engine.speak(utterance);
    } catch {
      this.complete(utterance, 'Playback failed. You can still read the answer.');
    }
  }

  pause(): void {
    if (!this.playing) return;
    window.speechSynthesis.pause();
    this.paused.set(true);
  }

  stop(): void {
    this.playback.stop(this.utterance);
    this.utterance = null;
    this.paused.set(false);
  }

  ngOnDestroy(): void {
    this.stop();
  }

  playbackStatus(): string {
    // A voice-list update changes the status only; it never queues the answer to speak.
    // Require another explicit Play click if the recruiter clicked before voices were ready.
    if (!this.waitingForVoices()) return this.status();
    if (this.playback.loadingVoices()) return 'Loading browser voices…';
    return this.matchingVoice() ? 'Voice ready. Click Play answer to listen.' : this.noMatchingVoice();
  }

  private matchingVoice(): SpeechSynthesisVoice | undefined {
    // Without an explicit reply language, use the browser preference; playback does not detect the text's language.
    const language = (this.language || navigator.language || 'en').toLowerCase();
    // Use only voices the browser marks as local to the device. Never fall back to
    // a remote voice: unlike microphone transcription, playback needs no provider request.
    const localVoices = this.playback.voices().filter(voice => voice.localService === true);
    return localVoices.find(v => v.lang.toLowerCase() === language)
      ?? localVoices.find(v => v.lang.toLowerCase().split('-')[0] === language.split('-')[0]);
  }

  private noMatchingVoice(): string {
    return 'No local voice is available for this language. You can still read the answer.';
  }

  private complete(utterance: SpeechSynthesisUtterance, status = ''): void {
    if (this.playback.active() !== utterance) return;
    this.playback.active.set(null);
    this.utterance = null;
    this.paused.set(false);
    this.status.set(status);
  }
}
