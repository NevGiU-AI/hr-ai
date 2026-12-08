import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../environments/environments';
import { DashboardComponent } from './dashboard.component';

describe('Dashboard summary freshness', () => {
  const url = `${environment.apiUrl}/dashboard/summary`;

  it('charts selected-job coverage and omits the percentage when there are no candidates', fakeAsync(() => {
    spyOnProperty(document, 'hidden', 'get').and.returnValue(false);
    TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(DashboardComponent);
    const http = TestBed.inject(HttpTestingController);
    const host: HTMLElement = fixture.nativeElement;
    const counts = { approvedJobs: 1, candidateRecords: 8, candidatesWithCurrentEvaluation: 3, currentCandidateJobPairs: 3 };
    try {
      fixture.detectChanges();
      http.expectOne(`${environment.apiUrl}/jobs`).flush([{ id: 7, title: 'Engineer' }]);
      tick();
      http.expectOne(url).flush(counts);
      fixture.detectChanges();
      expect(host.querySelector('.coverage-bar')).toBeNull();

      const job = host.querySelector<HTMLSelectElement>('#dashboard-job')!;
      job.value = '7';
      job.dispatchEvent(new Event('change'));
      tick();
      http.expectOne(`${url}?jobId=7`).flush(counts);
      fixture.detectChanges();
      expect(host.querySelector<HTMLElement>('.coverage-bar-filled')?.style.width).toBe('37.5%');
      expect(host.querySelector('.coverage-bar')?.getAttribute('aria-hidden')).toBe('true');
      const legend = host.querySelector('.coverage-legend')?.textContent?.replace(/\s+/g, ' ');
      expect(legend).toContain('3 with a current evaluation');
      expect(legend).toContain('5 without a current evaluation');

      fixture.componentInstance.refresh();
      http.expectOne(`${url}?jobId=7`).flush({
        ...counts, candidateRecords: 0, candidatesWithCurrentEvaluation: 0, currentCandidateJobPairs: 0,
      });
      fixture.detectChanges();
      expect(host.querySelector('.coverage-bar')).toBeNull();
      expect(host.querySelector('.dashboard-coverage')?.textContent).toContain('No candidate records');
      http.verify();
    } finally {
      fixture.destroy();
    }
  }));

  it('pauses polling while hidden, preserves failed refreshes, and resets on job changes', fakeAsync(() => {
    const hidden = spyOnProperty(document, 'hidden', 'get').and.returnValue(false);
    TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(DashboardComponent);
    const http = TestBed.inject(HttpTestingController);
    const content = () => fixture.nativeElement.textContent as string;
    try {
      fixture.detectChanges();
      http.expectOne(`${environment.apiUrl}/jobs`).flush([]);
      tick();
      http.expectOne(url).flush({
        approvedJobs: 12, candidateRecords: 34, candidatesWithCurrentEvaluation: 5, currentCandidateJobPairs: 6,
      });
      fixture.detectChanges();
      expect(content()).toContain('Last updated:');
      tick(30_000);
      http.expectOne(url).flush({}, { status: 503, statusText: 'Unavailable' });
      fixture.detectChanges();
      expect(content()).toContain('Showing the last successful counts.');
      expect(content()).toContain('34');

      hidden.and.returnValue(true);
      document.dispatchEvent(new Event('visibilitychange'));
      tick(30_000);
      http.expectNone(url);
      fixture.detectChanges();
      expect(content()).toContain('Dashboard counts are stale.');

      hidden.and.returnValue(false);
      document.dispatchEvent(new Event('visibilitychange'));
      tick();
      const resumed = http.expectOne(url);
      fixture.componentInstance.setJob('7');
      expect(resumed.cancelled).toBeTrue();
      tick();
      http.expectOne(`${url}?jobId=7`).flush({}, { status: 503, statusText: 'Unavailable' });
      fixture.detectChanges();
      expect(content()).toContain('Dashboard counts could not be loaded.');
      expect(content()).not.toContain('Last updated:');
      http.verify();
    } finally {
      fixture.destroy();
    }
  }));
});
