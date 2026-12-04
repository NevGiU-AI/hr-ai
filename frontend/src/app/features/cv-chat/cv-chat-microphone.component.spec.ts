import { CvChatMicrophoneComponent } from './cv-chat-microphone.component';
import { Subject } from 'rxjs';

describe('CvChatMicrophoneComponent', () => {
  it('shows only the notice matching the current recording mode', () => {
    const fixture = TestBed.createComponent(CvChatMicrophoneComponent);
    fixture.detectChanges();
    const content = () => fixture.nativeElement.textContent as string;
    expect(content()).toContain('Microphone preview: audio is discarded');
    expect(content()).not.toContain('Stopping sends the recording to OpenAI');

    fixture.componentRef.setInput('transcribe', () => new Subject<{ text: string }>());
    fixture.detectChanges();
    expect(content()).not.toContain('Microphone preview: audio is discarded');
    expect(content()).toContain('Stopping sends the recording to OpenAI');
  });
  let component: CvChatMicrophoneComponent;
  let stopTrack: jasmine.Spy;
  let stream: MediaStream;
  let request: jasmine.Spy;

  beforeEach(() => {
    component = new CvChatMicrophoneComponent();
    stopTrack = jasmine.createSpy('stop track');
    stream = { getTracks: () => [{ stop: stopTrack }] } as unknown as MediaStream;
    request = spyOn(navigator.mediaDevices, 'getUserMedia');
  });

  afterEach(() => component.ngOnDestroy());

  it('reports denied permission and returns to idle for retry', async () => {
    request.and.rejectWith(new DOMException('Denied', 'NotAllowedError'));
    await component.start();
    expect(component.state()).toBe('idle');
    expect(component.status()).toContain('access was denied');
  });

  it('releases a stream granted after cancellation without starting the recorder', async () => {
    let grant!: (stream: MediaStream) => void;
    request.and.returnValue(new Promise<MediaStream>(resolve => grant = resolve));
    const pending = component.start();
    expect(component.state()).toBe('requesting');
    component.cancel();
    grant(stream);
    await pending;
    expect(stopTrack).toHaveBeenCalledTimes(1);
    expect(component.state()).toBe('idle');
    expect(component.status()).toBe('Recording cancelled.');
  });

  it('stops active recording and releases its tracks when the composer is destroyed', async () => {
    request.and.resolveTo(stream);
    const recorder = {
      state: 'recording',
      start: jasmine.createSpy('start recorder'),
      stop: jasmine.createSpy('stop recorder'),
    };
    spyOn(window, 'MediaRecorder').and.returnValue(recorder as unknown as MediaRecorder);
    await component.start();
    expect(component.state()).toBe('recording');
    expect(recorder.start).toHaveBeenCalledTimes(1);
    component.ngOnDestroy();
    expect(recorder.stop).toHaveBeenCalledTimes(1);
    expect(stopTrack).toHaveBeenCalledTimes(1);
  });

  it('uploads only after Stop and emits the result as draft text', async () => {
    request.and.resolveTo(stream);
    const result = new Subject<{ text: string }>();
    component.transcribe = jasmine.createSpy('transcribe').and.returnValue(result);
    const emitted = jasmine.createSpy('draft text');
    component.transcript.subscribe(emitted);
    const recorder = {
      state: 'recording',
      start: jasmine.createSpy('start recorder'),
      stop: jasmine.createSpy('stop recorder'),
      ondataavailable: null as ((event: { data: Blob }) => void) | null,
      onstop: null as (() => void) | null,
    };
    spyOn(window, 'MediaRecorder').and.returnValue(recorder as unknown as MediaRecorder);

    await component.start();
    expect(component.transcribe).not.toHaveBeenCalled();
    component.stop();
    expect(stopTrack).toHaveBeenCalledTimes(1);
    recorder.ondataavailable?.({ data: new Blob(['mock audio']) });
    recorder.onstop?.();
    expect(component.transcribe).toHaveBeenCalledTimes(1);
    expect(emitted).not.toHaveBeenCalled();

    result.next({ text: 'Editable draft' });
    expect(emitted).toHaveBeenCalledOnceWith('Editable draft');
    expect(component.state()).toBe('idle');
  });
});
import { TestBed } from '@angular/core/testing';
