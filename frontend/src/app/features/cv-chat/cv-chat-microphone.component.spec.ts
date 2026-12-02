import { CvChatMicrophoneComponent } from './cv-chat-microphone.component';

describe('CvChatMicrophoneComponent', () => {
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
});
