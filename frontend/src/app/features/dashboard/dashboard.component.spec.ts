import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { fakeAsync, TestBed, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { environment } from '../../../environments/environments';
import { DashboardComponent } from './dashboard.component';

describe('Dashboard summary freshness', () => {
  const url = `${environment.apiUrl}/dashboard/summary`;

  it('loads the organization job chart only on demand and scales bars by the highest count', fakeAsync(() => {
    spyOnProperty(document, 'hidden', 'get').and.returnValue(false);
    TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(DashboardComponent);
    const http = TestBed.inject(HttpTestingController);
    const host: HTMLElement = fixture.nativeElement;
    const activityUrl = `${environment.apiUrl}/dashboard/job-activity`;
    try {
      fixture.detectChanges();
      http.expectOne(`${environment.apiUrl}/jobs`).flush([]);
      tick();
      http.expectOne(url).flush({ approvedJobs: 3, candidateRecords: 8, candidatesWithCurrentEvaluation: 4, currentCandidateJobPairs: 6 });
      http.expectNone(activityUrl);
      host.querySelector<HTMLButtonElement>('[aria-controls="job-activity-results"]')!.click();
      fixture.detectChanges();
      http.expectOne(activityUrl).flush([
        { jobId: 7, jobTitle: 'Engineer', evaluatedCandidates: 4 },
        { jobId: 8, jobTitle: 'Analyst', evaluatedCandidates: 2 },
        { jobId: 9, jobTitle: 'Designer', evaluatedCandidates: 0 },
      ]);
      fixture.detectChanges();
      expect(Array.from(host.querySelectorAll<HTMLElement>('.job-activity-track span')).map(bar => bar.style.width))
        .toEqual(['100%', '50%', '0%']);
      expect(host.querySelector('.job-activity-list')?.textContent).toContain('Designer');
      http.verify();
    } finally {
      fixture.destroy();
    }
  }));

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

      host.querySelector<HTMLButtonElement>('.dashboard-coverage button')!.click();
      http.expectOne(req => req.url === `${environment.apiUrl}/dashboard/unevaluated-candidates`
        && req.params.get('jobId') === '7' && req.params.get('page') === '0').flush({
        page: 0, size: 2, total: 5, items: [
          { candidateId: 9, candidateName: 'Candidate Nine' },
          { candidateId: 10, candidateName: 'Candidate Ten' },
        ],
      });
      fixture.detectChanges();
      expect(host.querySelector('.dashboard-coverage')?.nextElementSibling?.getAttribute('aria-labelledby'))
        .toBe('dashboard-coverage-title');

      host.querySelectorAll<HTMLButtonElement>('.coverage-pagination button')[1].click();
      http.expectOne(req => req.url === `${environment.apiUrl}/dashboard/unevaluated-candidates`
        && req.params.get('jobId') === '7' && req.params.get('page') === '1').flush({
        page: 1, size: 2, total: 5, items: [
          { candidateId: 11, candidateName: 'Ada Recruit' },
          { candidateId: 12, candidateName: null },
        ],
      });
      fixture.detectChanges();
      expect(host.querySelector('.coverage-results-count')?.textContent?.replace(/\s+/g, ' '))
        .toContain('Showing 3–4 of 5 matching records');
      const links = Array.from(host.querySelectorAll<HTMLAnchorElement>('.coverage-candidates a'));
      expect(links.map(link => link.getAttribute('href'))).toEqual([
        '/candidates/import?candidateId=11', '/candidates/import?candidateId=12',
      ]);
      expect(links[1].textContent).toContain('Candidate 12');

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
