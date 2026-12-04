import { TestBed } from '@angular/core/testing';
import { CvChatPlayback, CvChatPlaybackComponent } from './cv-chat-playback.component';

describe('CvChatPlaybackComponent', () => {
  const voice = { lang: 'en-US', localService: true } as SpeechSynthesisVoice;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [CvChatPlayback] });
  });

  it('waits for delayed browser voices without starting playback automatically', () => {
    const engine = window.speechSynthesis;
    const voices = spyOn(engine, 'getVoices').and.returnValue([]);
    const speak = spyOn(engine, 'speak');
    spyOn(window, 'SpeechSynthesisUtterance').and.callFake(function (text?: string) {
      return { text } as SpeechSynthesisUtterance;
    });
    const fixture = TestBed.createComponent(CvChatPlaybackComponent);
    fixture.componentRef.setInput('text', 'Example answer');
    fixture.componentRef.setInput('language', 'en');
    expect(voices).toHaveBeenCalled();
    fixture.componentInstance.play();
    expect(fixture.componentInstance.playbackStatus()).toContain('Loading browser voices');
    voices.and.returnValue([voice]);
    engine.dispatchEvent(new Event('voiceschanged'));
    expect(fixture.componentInstance.playbackStatus()).toContain('Voice ready');
    expect(speak).not.toHaveBeenCalled();
    fixture.componentInstance.play();
    expect(speak).toHaveBeenCalledTimes(1);
  });

  it('requires explicit Play, uses a matching local voice, and cancels on destroy', () => {
    const engine = window.speechSynthesis;
    spyOn(engine, 'getVoices').and.returnValue([voice]);
    // A native utterance setter only accepts real browser voice objects, not our fake voice.
    spyOn(window, 'SpeechSynthesisUtterance').and.callFake(function (text?: string) {
      return { text } as SpeechSynthesisUtterance;
    });
    const speak = spyOn(engine, 'speak');
    const cancel = spyOn(engine, 'cancel');
    const pause = spyOn(engine, 'pause');
    const resume = spyOn(engine, 'resume');
    const fixture = TestBed.createComponent(CvChatPlaybackComponent);
    fixture.componentRef.setInput('text', 'Example answer');
    fixture.componentRef.setInput('language', 'en');
    fixture.detectChanges();
    expect(speak).not.toHaveBeenCalled();

    fixture.componentInstance.rate = 1.25;
    fixture.componentInstance.play();
    const answer = speak.calls.mostRecent().args[0];
    expect(answer.voice).toBe(voice);
    expect(answer.rate).toBe(1.25);
    fixture.componentInstance.pause();
    expect(pause).toHaveBeenCalledTimes(1);
    fixture.componentInstance.play();
    expect(resume).toHaveBeenCalledTimes(1);
    expect(speak).toHaveBeenCalledTimes(1);

    fixture.destroy();
    expect(cancel).toHaveBeenCalledTimes(1);
  });

  it('does not fall back to a remote voice when the answer language has no local match', () => {
    const engine = window.speechSynthesis;
    spyOn(engine, 'getVoices').and.returnValue([voice, { lang: 'fr-FR', localService: false } as SpeechSynthesisVoice]);
    const speak = spyOn(engine, 'speak');
    const fixture = TestBed.createComponent(CvChatPlaybackComponent);
    fixture.componentRef.setInput('text', 'Réponse de test');
    fixture.componentRef.setInput('language', 'fr');
    fixture.componentInstance.play();
    expect(speak).not.toHaveBeenCalled();
    expect(fixture.componentInstance.status()).toContain('No local voice');
  });
});
