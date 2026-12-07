import { AsyncPipe, DecimalPipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { BehaviorSubject, catchError, map, of, startWith, switchMap } from 'rxjs';
import { environment } from '../../../environments/environments';
import { CvIngestionService } from '../cv-ingestion/services/cv-ingestion.service';

type Group = 'CANDIDATE' | 'PAIR';
interface Summary {
  approvedJobs: number;
  candidateRecords: number;
  candidatesWithCurrentEvaluation: number;
  currentCandidateJobPairs: number;
}
interface EvaluationPage {
  total: number;
  page: number;
  size: number;
  items: { candidateId: number; jobId: number; evaluationId: number }[];
}

@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [AsyncPipe, DecimalPipe, RouterLink],
  templateUrl: './dashboard.component.html',
})
export class DashboardComponent {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiUrl}/dashboard`;
  private readonly filter = new BehaviorSubject('');
  private readonly drillDown = new BehaviorSubject<{ group: Group; jobId: string; page: number } | null>(null);
  readonly jobs$ = inject(CvIngestionService).getJobs().pipe(catchError(() => of(null)));

  // The backend owns all counting rules. Cancel outdated reads when the filter changes.
  readonly summary$ = this.filter.pipe(switchMap(jobId =>
    this.http.get<Summary>(`${this.base}/summary`, { params: jobId ? { jobId } : {} }).pipe(
      map(data => ({ data, failed: false })),
      catchError(() => of({ data: null, failed: true })),
      startWith({ data: null, failed: false }),
    ),
  ));

  readonly evaluations$ = this.drillDown.pipe(switchMap(selection => {
    if (!selection) return of(null);
    const { group, jobId, page } = selection;
    const params: Record<string, string | number> = { groupBy: group, page };
    if (jobId) params['jobId'] = jobId;
    return this.http.get<EvaluationPage>(`${this.base}/evaluations`, { params }).pipe(
      map(data => ({ group, data, failed: false })),
      catchError(() => of({ group, data: null, failed: true })),
      startWith({ group, data: null, failed: false }),
    );
  }));

  setJob(jobId: string): void {
    this.drillDown.next(null);
    this.filter.next(jobId);
  }

  openEvaluations(group: Group): void {
    this.drillDown.next({ group, jobId: this.filter.value, page: 0 });
  }

  changePage(page: number): void {
    const selection = this.drillDown.value;
    if (selection && page >= 0) this.drillDown.next({ ...selection, page });
  }

  closeEvaluations(): void {
    this.drillDown.next(null);
  }
}
