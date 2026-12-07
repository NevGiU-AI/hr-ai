import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../environments/environments';
import { DashboardComponent } from './dashboard.component';

describe('Dashboard summary freshness', () => {
  const url = `${environment.apiUrl}/dashboard/summary`;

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
