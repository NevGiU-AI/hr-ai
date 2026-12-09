import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, fakeAsync, TestBed, tick } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of, Subject, throwError } from 'rxjs';
import { Candidate, CandidateDetails, CvArchiveImportResult, CvImportResult, EvaluationHistoryItem,
  EvaluationResponse, Job } from '../../models/cv-ingestion.models';
import { CvIngestionService } from '../../services/cv-ingestion.service';
import { CvChatService } from '../../services/cv-chat.service';
import { CvChatToolDiscoveryResponse } from '../../models/cv-chat.models';
import { CvWorkspaceComponent } from './cv-workspace.component';
import { AuthService } from '../../../../core/auth/auth.service';

describe('CvWorkspaceComponent', () => {
  let fixture: ComponentFixture<CvWorkspaceComponent>;
  let component: CvWorkspaceComponent;
  let service: jasmine.SpyObj<CvIngestionService>;
  let chatService: jasmine.SpyObj<CvChatService>;
  const auth = { user: { id: 1, email: 'admin@example.com', organizationId: 'tenant-a', roles: ['ADMIN'] } };

  const candidate: Candidate = {
    id: 7, name: 'Ada Lovelace', email: 'ada@example.com', currentTitle: null, cvText: 'Engineer',
  };
  const job: Job = { id: 12, title: 'Backend Engineer', level: 'Senior', summary: 'Build APIs' };

  beforeEach(async () => {
    // Each test starts as an administrator; authorization tests may temporarily change this role list.
    auth.user.roles = ['ADMIN'];
    service = jasmine.createSpyObj<CvIngestionService>('CvIngestionService', [
      'uploadPdf', 'uploadArchive', 'importInitial', 'getCandidates', 'getJobs', 'evaluate', 'eraseCandidate',
      'getCandidateDetails', 'downloadOriginal', 'deleteOriginal', 'updateLegalHold',
      'updateCandidateMetadata', 'reprocessDocument',
      'getEvaluationHistory',
    ]);
    chatService = jasmine.createSpyObj<CvChatService>('CvChatService', [
      'ask', 'searchCandidates', 'compare', 'discoverWithTools', 'planConfirmedScope',
    ]);
    chatService.discoverWithTools.and.returnValue(of({
      kind: 'CANDIDATE_CONFIRMATION_REQUIRED', message: 'Confirm the candidate cards.',
      candidateScope: { message: 'Compare Ada and Grace', references: [] },
    }));
    chatService.planConfirmedScope.and.returnValue(of({
      kind: 'CONFIRMED_SCOPE_READY', message: 'Confirmed scope is ready.',
    }));
    service.getCandidates.and.returnValue(of([candidate]));
    service.getJobs.and.returnValue(of([job]));
    service.getCandidateDetails.and.returnValue(of(candidateDetails()));
    service.getEvaluationHistory.and.returnValue(of([historyItem()]));

    await TestBed.configureTestingModule({
      imports: [CvWorkspaceComponent],
      providers: [
        provideRouter([]),
        { provide: CvIngestionService, useValue: service },
        { provide: CvChatService, useValue: chatService },
        { provide: AuthService, useValue: auth },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(CvWorkspaceComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('loads candidates and jobs and selects defaults', () => {
    expect(service.getCandidates).toHaveBeenCalled();
    expect(service.getJobs).toHaveBeenCalled();
    expect(component.selectedCandidateId).toBe(7);
    expect(component.selectedJobId).toBe(12);
    expect(component.languageComparisonJobId).toBeNull();
    expect(service.getCandidateDetails).toHaveBeenCalledOnceWith(7);
    expect(service.getEvaluationHistory).toHaveBeenCalledOnceWith(7);
  });

  it('opens and scrolls to the linked evaluation on the initial history load', fakeAsync(() => {
    const snapshot = TestBed.inject(ActivatedRoute).snapshot;
    spyOnProperty(snapshot, 'queryParamMap', 'get').and.returnValue(convertToParamMap({ candidateId: '7' }));
    snapshot.fragment = 'evaluation-42';
    const history = new Subject<EvaluationHistoryItem[]>();
    service.getEvaluationHistory.and.returnValue(history);
    spyOn(window.history, 'replaceState');
    const linked = TestBed.createComponent(CvWorkspaceComponent);
    linked.detectChanges();

    history.next([{ ...historyItem(), id: 41 }, { ...historyItem(), id: 42 }]);
    history.complete();
    linked.detectChanges();

    const target: HTMLDetailsElement = linked.nativeElement.querySelector('#evaluation-42');
    const other: HTMLDetailsElement = linked.nativeElement.querySelector('#evaluation-41');
    const scroll = spyOn(target, 'scrollIntoView');
    tick();
    expect(target.open).toBeTrue();
    expect(other.open).toBeFalse();
    expect(scroll).toHaveBeenCalledOnceWith({ behavior: 'auto', block: 'start' });
  }));

  it('rejects a non-PDF selection', () => {
    const input = document.createElement('input');
    Object.defineProperty(input, 'files', { value: [new File(['x'], 'candidate.txt')] });
    component.selectPdf({ target: input } as unknown as Event);
    expect(component.pdfFile).toBeNull();
    expect(component.error).toContain('.PDF');
  });

  it('rejects an oversized ZIP selection', () => {
    const file = new File(['x'], 'candidates.zip');
    Object.defineProperty(file, 'size', { value: component.maxArchiveBytes + 1 });
    const input = document.createElement('input');
    Object.defineProperty(input, 'files', { value: [file] });
    component.selectArchive({ target: input } as unknown as Event);
    expect(component.archiveFile).toBeNull();
    expect(component.error).toContain('100 MB');
  });

  it('uploads a PDF, renders its result, and refreshes candidates', () => {
    const imported = importResult('IMPORTED');
    service.uploadPdf.and.returnValue(of(imported));
    component.pdfFile = new File(['%PDF'], 'ada.pdf', { type: 'application/pdf' });
    component.uploadPdf();
    fixture.detectChanges();

    expect(service.uploadPdf).toHaveBeenCalled();
    expect(component.result?.imported).toBe(1);
    expect(service.getCandidates).toHaveBeenCalledTimes(2);
    expect(fixture.nativeElement.textContent).toContain('IMPORTED');
  });

  it('disables conflicting actions while an archive request is active', () => {
    const pending = new Subject<CvArchiveImportResult>();
    service.uploadArchive.and.returnValue(pending);
    component.archiveFile = new File(['zip'], 'candidates.zip');
    component.uploadArchive();
    fixture.detectChanges();

    expect(component.busyAction).toBe('archive');
    const buttons = fixture.debugElement.queryAll(By.css('button'));
    expect(buttons.every((button) => button.nativeElement.disabled)).toBeTrue();
    pending.next(archiveResult([importResult('IMPORTED')]));
    pending.complete();
    expect(component.busyAction).toBeNull();
  });

  it('shows duplicate, review, skipped, and failed archive outcomes', () => {
    const results = ['DUPLICATE', 'NEEDS_REVIEW', 'SKIPPED', 'FAILED'].map((status) =>
      importResult(status as CvImportResult['status']));
    service.importInitial.and.returnValue(of(archiveResult(results)));
    component.importInitial();
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent;
    expect(text).toContain('DUPLICATE');
    expect(text).toContain('NEEDS_REVIEW');
    expect(text).toContain('SKIPPED');
    expect(text).toContain('FAILED');
  });

  it('does not evaluate until explicitly requested', () => {
    expect(service.evaluate).not.toHaveBeenCalled();
    const response = evaluationResponse();
    service.evaluate.and.returnValue(of(response));
    component.evaluate();
    expect(service.evaluate).toHaveBeenCalledOnceWith(7, 12);
  });

  it('renders tenant-scoped candidate details and ingestion history', () => {
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent;
    expect(text).toContain('Candidate details');
    expect(text).toContain('ada.pdf');
    expect(text).toContain('Original stored');
    expect(text).toContain('Download original');
  });

  it('asks about the selected candidate and renders linked citations', () => {
    chatService.ask.and.returnValue(of({
      answer: 'Ada lists Java experience [CV-2].',
      citations: [{ reference: 'CV-2', candidateId: 7, documentId: 2, pageNumber: null,
        excerpt: 'Java engineer' }],
    }));
    component.chatQuestion = '  Which skills are stated?  ';

    component.askCv();
    fixture.detectChanges();

    expect(chatService.ask).toHaveBeenCalledOnceWith(7, 'Which skills are stated?');
    expect(fixture.nativeElement.textContent).toContain('Ada lists Java experience');
    const citation = fixture.debugElement.query(By.css('.citation-list a'));
    // The full candidate-workspace route prevents <base href="/"> from resolving the link through the default route.
    expect(citation.nativeElement.getAttribute('href')).toBe('/candidates/import#cv-document-2');
    expect(citation.nativeElement.textContent).toContain('CV document 2');
  });

  it('searches partial names and selects one explicit candidate ID', () => {
    chatService.searchCandidates.and.returnValue(of({
      candidates: [{ id: 8, name: 'Fanon Jupkwo', currentTitle: 'Java Engineer' }],
      truncated: false,
    }));
    service.getCandidateDetails.and.returnValue(of({ ...candidateDetails(), id: 8, name: 'Fanon Jupkwo' }));
    component.candidateSearchQuery = '  Fanon  ';

    component.searchCandidates();
    fixture.detectChanges();

    expect(chatService.searchCandidates).toHaveBeenCalledOnceWith('Fanon');
    expect(fixture.nativeElement.textContent).toContain('Fanon Jupkwo');
    component.chooseCandidate(component.candidateSearchResults[0]);

    expect(component.selectedCandidateId).toBe(8);
    expect(component.candidateSearchQuery).toBe('Fanon Jupkwo');
    expect(component.candidateSearchResults).toEqual([]);
    expect(service.getCandidateDetails).toHaveBeenCalledWith(8);
  });

  it('shows when candidate search results were truncated', () => {
    chatService.searchCandidates.and.returnValue(of({
      candidates: [{ id: 8, name: 'Alex Smith', currentTitle: null }],
      truncated: true,
    }));
    component.candidateSearchQuery = 'Alex';

    component.searchCandidates();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('More candidates match');
  });

  it('shows a tenant-safe empty result after a completed search', () => {
    chatService.searchCandidates.and.returnValue(of({ candidates: [], truncated: false }));
    component.candidateSearchQuery = 'Missing';

    component.searchCandidates();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('No candidates matched this name in your organization');
  });

  it('does not search names shorter than the backend minimum', () => {
    component.candidateSearchQuery = 'A';

    component.searchCandidates();

    expect(chatService.searchCandidates).not.toHaveBeenCalled();
  });

  it('renders structured candidate-search errors', () => {
    chatService.searchCandidates.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 503, error: { message: 'Candidate search is temporarily unavailable' },
    })));
    component.candidateSearchQuery = 'Fanon';

    component.searchCandidates();
    fixture.detectChanges();

    expect(component.candidateSearchError).toBe('Candidate search is temporarily unavailable');
    expect(fixture.nativeElement.textContent).toContain('Candidate search is temporarily unavailable');
  });

  it('maintains a distinct explicit candidate comparison scope', () => {
    component.addCurrentCandidateToComparison();
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    fixture.detectChanges();

    expect(component.comparisonCandidates.map((item) => item.id)).toEqual([7, 8]);
    expect(component.selectedCandidateId).toBe(7);
    expect(fixture.nativeElement.textContent).toContain('2/5 selected');
    expect(fixture.nativeElement.textContent).toContain('Grace Hopper');

    component.removeComparisonCandidate(7);
    expect(component.comparisonCandidates.map((item) => item.id)).toEqual([8]);
  });

  it('proposes tenant-scoped cards from natural language without comparing before confirmation', () => {
    chatService.discoverWithTools.and.returnValue(of({
      kind: 'CANDIDATE_CONFIRMATION_REQUIRED', message: 'Confirm the candidate cards.',
      candidateScope: {
        message: 'Compare Ada Lovelace and Grace',
        references: [
          { requestedName: 'Ada Lovelace', status: 'CHOICES', truncated: false,
            candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
          { requestedName: 'Grace', status: 'CHOICES', truncated: false, candidates: [
            { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
            { id: 9, name: 'Grace Murray', currentTitle: 'Developer' },
          ] },
        ],
      },
    }));
    component.languageComparisonMessage = '  Compare Ada Lovelace and Grace  ';

    component.proposeLanguageScope();
    fixture.detectChanges();

    expect(chatService.discoverWithTools).toHaveBeenCalledOnceWith('Compare Ada Lovelace and Grace');
    expect(chatService.compare).not.toHaveBeenCalled();
    expect(component.languageScopeSelections[0]).toBeNull();
    expect(component.languageScopeSelections[1]).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Grace Hopper');
    expect(fixture.nativeElement.textContent).toContain('Confirm candidate scope');
  });

  it('requires explicit confirmation before copying language-first cards into comparison scope', () => {
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace for backend engineering',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'CHOICES', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      null,
    ];

    component.confirmLanguageScope();
    expect(component.comparisonCandidates).toEqual([]);
    expect(component.languageScopeError).toContain('Choose one candidate card');

    component.selectLanguageCandidate(1, { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.confirmLanguageScope();

    expect(component.comparisonCandidates.map((item) => item.id)).toEqual([7, 8]);
    expect(component.comparisonQuestion).toBe('Compare Ada and Grace for backend engineering');
    expect(chatService.planConfirmedScope).toHaveBeenCalledOnceWith(
      'Compare Ada and Grace for backend engineering', [7, 8], null);
    expect(chatService.compare).not.toHaveBeenCalled();
  });

  it('stops before candidate-card lookup when tool discovery requests clarification', () => {
    chatService.discoverWithTools.and.returnValue(of({
      kind: 'CLARIFICATION_REQUIRED', message: 'Please name at least two candidates.',
      candidateScope: null,
    }));
    component.languageComparisonMessage = 'Compare suitable candidates';

    component.proposeLanguageScope();
    fixture.detectChanges();

    expect(component.languageScopeResponse).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Please name at least two candidates.');
  });

  it('clears a previous language-confirmed scope as soon as a new discovery request starts', () => {
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace for this approved job',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];
    component.languageComparisonJobId = 12;
    component.confirmLanguageScope();
    component.comparisonResponse = { answer: 'Old answer', candidates: [], citations: [] };

    const pending = new Subject<CvChatToolDiscoveryResponse>();
    chatService.discoverWithTools.and.returnValue(pending);
    component.languageComparisonMessage = 'Compare their religions for this approved job';

    component.proposeLanguageScope();

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.comparisonQuestion).toBe('');
    expect(component.comparisonJobId).toBeNull();
    expect(component.comparisonResponse).toBeNull();
    expect(component.languageComparisonJobId).toBe(12);
  });

  it('keeps an independently assembled picker-first scope when language discovery is refused', () => {
    component.addComparisonCandidate({ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.comparisonQuestion = 'Compare backend experience';
    chatService.discoverWithTools.and.returnValue(of({
      kind: 'REFUSED', message: 'Sensitive comparison is not allowed.', candidateScope: null,
    }));
    component.languageComparisonMessage = 'Compare their religions';

    component.proposeLanguageScope();

    expect(component.comparisonCandidates.map((item) => item.id)).toEqual([7, 8]);
    expect(component.comparisonQuestion).toBe('Compare backend experience');
    expect(component.languageWorkflowOutcome?.kind).toBe('REFUSED');
  });

  it('fails closed when confirmation does not include cards from the same discovery request', () => {
    chatService.discoverWithTools.and.returnValue(of({
      kind: 'CANDIDATE_CONFIRMATION_REQUIRED', message: 'Confirm the candidate cards.', candidateScope: null,
    }));
    component.languageComparisonMessage = 'Compare Ada and Grace';

    component.proposeLanguageScope();

    expect(component.languageScopeResponse).toBeNull();
    expect(component.languageScopeSelections).toEqual([]);
    expect(component.languageScopeError).toContain('Candidate cards were not returned');
  });

  it('ignores a stale discovery response and keeps the latest candidate-card request authoritative', () => {
    const first = new Subject<CvChatToolDiscoveryResponse>();
    const second = new Subject<CvChatToolDiscoveryResponse>();
    chatService.discoverWithTools.and.returnValues(first, second);

    component.languageComparisonMessage = 'Compare Ada and Grace';
    component.proposeLanguageScope();
    // Simulate a future caller that permits replacing an in-flight discovery request; the request token must still
    // prevent its late response from replacing the newer scope.
    component.languageScopeBusy = false;
    component.languageComparisonMessage = 'Compare Linus and Margaret';
    component.proposeLanguageScope();

    first.next(discoveryResponse('Compare Ada and Grace', 7, 8));
    first.complete();
    expect(component.languageScopeResponse).toBeNull();

    second.next(discoveryResponse('Compare Linus and Margaret', 10, 11));
    second.complete();
    expect(component.languageScopeResponse?.message).toBe('Compare Linus and Margaret');
    expect(component.languageScopeResponse?.references.flatMap((reference) => reference.candidates.map((item) => item.id)))
      .toEqual([10, 11]);
  });

  it('does not copy confirmed cards when planning refuses the request', () => {
    chatService.planConfirmedScope.and.returnValue(of({
      kind: 'REFUSED', message: 'This request is outside the permitted workflow.',
    }));
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace by religion',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];

    component.confirmLanguageScope();

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.languageWorkflowOutcome?.kind).toBe('REFUSED');
  });

  it('includes only an explicitly selected comparison job and ignores stale planning results', () => {
    const result = new Subject<{ kind: 'CONFIRMED_SCOPE_READY'; message: string }>();
    chatService.planConfirmedScope.and.returnValue(result);
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];

    component.languageComparisonJobId = 12;
    component.confirmLanguageScope();
    expect(chatService.planConfirmedScope).toHaveBeenCalledOnceWith('Compare Ada and Grace', [7, 8], 12);

    component.selectLanguageComparisonJob(null);
    result.next({ kind: 'CONFIRMED_SCOPE_READY', message: 'Ready.' });
    result.complete();

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.languageWorkflowOutcome).toBeNull();
  });

  it('rejects the same candidate being confirmed for two language references', () => {
    const ada = { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' };
    component.languageScopeResponse = {
      message: 'Compare Ada and Lovelace',
      references: [
        { requestedName: 'Ada', status: 'CHOICES', candidates: [ada], truncated: false },
        { requestedName: 'Lovelace', status: 'CHOICES', candidates: [ada], truncated: false },
      ],
    };
    component.languageScopeSelections = [ada, ada];

    component.confirmLanguageScope();

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.languageScopeError).toContain('different candidate');
  });

  it('enforces the five-candidate comparison limit without changing the confirmed scope', () => {
    [7, 8, 9, 10, 11].forEach((id) => component.addComparisonCandidate({
      id, name: `Candidate ${id}`, currentTitle: null,
    }));

    component.addComparisonCandidate({ id: 12, name: 'Candidate 12', currentTitle: null });

    expect(component.comparisonCandidates.length).toBe(5);
    expect(component.comparisonCandidates.some((item) => item.id === 12)).toBeFalse();
    expect(component.comparisonError).toBe('Select no more than 5 candidates.');
  });

  it('compares the confirmed candidates and renders candidate-labelled citations', () => {
    component.addComparisonCandidate({ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    chatService.compare.and.returnValue(of({
      answer: 'Ada lists Java [CV-2], while Grace lists distributed systems [CV-3].',
      candidates: component.comparisonCandidates,
      citations: [
        { reference: 'CV-2', candidateId: 7, documentId: 2, pageNumber: null, excerpt: 'Java engineer' },
        { reference: 'CV-3', candidateId: 8, documentId: 3, pageNumber: null, excerpt: 'Distributed systems' },
      ],
    }));
    component.comparisonQuestion = '  Compare backend experience  ';

    component.compareCandidates();
    fixture.detectChanges();

    expect(chatService.compare).toHaveBeenCalledOnceWith([7, 8], 'Compare backend experience', null);
    expect(fixture.nativeElement.textContent).toContain('Ada lists Java');
    expect(fixture.nativeElement.textContent).toContain('Ada Lovelace · CV document 2');
    expect(fixture.nativeElement.textContent).toContain('Grace Hopper · CV document 3');
  });

  it('retries citation scrolling until asynchronously rendered candidate details contain the target', fakeAsync(() => {
    const target = { scrollIntoView: jasmine.createSpy('scrollIntoView') } as unknown as HTMLElement;
    const targetLookup = spyOn(document, 'getElementById').and.returnValues(null, null, target);
    spyOn(window.history, 'replaceState');

    component.openComparisonCitation(
      { reference: 'CV-2', candidateId: 7, documentId: 2, pageNumber: null, excerpt: 'Java engineer' },
      new Event('click'),
    );

    tick(0);
    expect(target.scrollIntoView).not.toHaveBeenCalled();
    tick(50);
    expect(target.scrollIntoView).not.toHaveBeenCalled();
    tick(50);

    expect(targetLookup).toHaveBeenCalledTimes(3);
    expect(target.scrollIntoView).toHaveBeenCalledOnceWith({ behavior: 'auto', block: 'start' });
    expect(window.history.replaceState).toHaveBeenCalledWith(
      null, '', `${window.location.pathname}${window.location.search}#cv-document-2`,
    );
  }));

  it('stops citation scrolling retries when a stale document target never renders', fakeAsync(() => {
    const targetLookup = spyOn(document, 'getElementById').and.returnValue(null);

    component.openComparisonCitation(
      { reference: 'CV-404', candidateId: 7, documentId: 404, pageNumber: null, excerpt: 'Missing' },
      new Event('click'),
    );

    tick(2000);

    // One immediate lookup plus twenty bounded retries prevents a stale citation from polling indefinitely.
    expect(targetLookup).toHaveBeenCalledTimes(21);
  }));

  it('carries the confirmed approved job into the final comparison request', () => {
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace for this approved job',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];
    component.languageComparisonJobId = 12;
    chatService.compare.and.returnValue(of({ answer: 'Grounded', candidates: [], citations: [] }));

    component.confirmLanguageScope();
    component.compareCandidates();

    expect(component.comparisonJobId).toBe(12);
    expect(chatService.compare).toHaveBeenCalledOnceWith(
      [7, 8], 'Compare Ada and Grace for this approved job', 12);
    expect(component.comparisonResponse?.answer).toBe('Grounded');
  });

  it('clears a confirmed no-job language scope when the recruiter selects a job', () => {
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace for backend experience',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];
    component.confirmLanguageScope();
    expect(component.comparisonCandidates.length).toBe(2);

    component.selectLanguageComparisonJob(12);

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.comparisonQuestion).toBe('');
    expect(component.comparisonJobId).toBeNull();
    expect(component.languageComparisonJobId).toBe(12);
  });

  it('invalidates a language-confirmed job after the recruiter edits candidates and selects another job', () => {
    component.languageScopeResponse = {
      message: 'Compare Ada and Grace for this approved job',
      references: [
        { requestedName: 'Ada', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' }] },
        { requestedName: 'Grace', status: 'RESOLVED', truncated: false,
          candidates: [{ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' }] },
      ],
    };
    component.languageScopeSelections = [
      { id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' },
      { id: 8, name: 'Grace Hopper', currentTitle: 'Architect' },
    ];
    component.languageComparisonJobId = 12;
    component.confirmLanguageScope();
    component.addComparisonCandidate({ id: 9, name: 'Katherine Johnson', currentTitle: 'Engineer' });

    component.selectLanguageComparisonJob(13);

    expect(component.comparisonCandidates).toEqual([]);
    expect(component.comparisonJobId).toBeNull();
    expect(component.languageComparisonJobId).toBe(13);
  });

  it('discards a late comparison response after the recruiter changes the candidate scope', () => {
    const pending = new Subject<never>();
    component.addComparisonCandidate({ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.comparisonQuestion = 'Compare backend experience';
    chatService.compare.and.returnValue(pending);

    component.compareCandidates();
    component.removeComparisonCandidate(8);
    pending.next({
      answer: 'Stale answer', candidates: [], citations: [],
    } as never);
    pending.complete();

    expect(component.comparisonResponse).toBeNull();
  });

  it('discards a late comparison response after the confirmed job changes', () => {
    const pending = new Subject<never>();
    component.addComparisonCandidate({ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.comparisonQuestion = 'Compare for this approved job';
    component.comparisonJobId = 12;
    chatService.compare.and.returnValue(pending);

    component.compareCandidates();
    component.comparisonJobId = 13;
    pending.next({
      answer: 'Stale answer', candidates: [], citations: [],
    } as never);
    pending.complete();

    expect(component.comparisonResponse).toBeNull();
  });

  it('keeps comparison input available after a structured provider error', () => {
    component.addComparisonCandidate({ id: 7, name: 'Ada Lovelace', currentTitle: 'Engineer' });
    component.addComparisonCandidate({ id: 8, name: 'Grace Hopper', currentTitle: 'Architect' });
    component.comparisonQuestion = 'Compare backend experience';
    chatService.compare.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 502, error: { message: 'CV chat provider is unavailable' },
    })));

    component.compareCandidates();
    fixture.detectChanges();

    expect(component.comparisonError).toBe('CV chat provider is unavailable');
    expect(component.comparisonQuestion).toBe('Compare backend experience');
    expect(fixture.nativeElement.textContent).toContain('Retry');
  });

  it('renders a controlled safe response without requiring citations', () => {
    chatService.ask.and.returnValue(of({
      kind: 'INSUFFICIENT_EVIDENCE',
      answer: 'No supporting material was found for this question.',
      citations: [],
    }));
    component.chatQuestion = 'Does the CV state a Kubernetes certification?';

    component.askCv();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('No supporting material was found');
    expect(fixture.nativeElement.textContent).toContain('no source citation is required');
  });

  it('prevents duplicate chat submissions while a request is active', () => {
    const pending = new Subject<never>();
    chatService.ask.and.returnValue(pending);
    component.chatQuestion = 'Summarize the stated skills.';

    component.askCv();
    component.askCv();
    fixture.detectChanges();

    expect(chatService.ask).toHaveBeenCalledTimes(1);
    expect(component.chatBusy).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('Reviewing the authorized CV evidence');
  });

  it('shows a structured chat error and keeps the question available for retry', () => {
    chatService.ask.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 502, error: { message: 'CV chat provider is unavailable' },
    })));
    component.chatQuestion = 'Summarize the CV.';

    component.askCv();
    fixture.detectChanges();

    expect(component.chatError).toBe('CV chat provider is unavailable');
    expect(component.chatQuestion).toBe('Summarize the CV.');
    expect(fixture.nativeElement.textContent).toContain('Retry');
  });

  it('does not expose misleading browser status text for an unstructured chat failure', () => {
    chatService.ask.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 500, statusText: 'OK',
    })));
    component.chatQuestion = 'Summarize the CV.';

    component.askCv();

    expect(component.chatError).toBe('The service is temporarily unavailable. Please try again later.');
    expect(component.chatError).not.toContain('500 OK');
  });

  it('does not offer CV chat to a read-only user', () => {
    auth.user.roles = ['READ_ONLY'];
    fixture.detectChanges();

    expect(fixture.debugElement.query(By.css('.cv-chat'))).toBeNull();
    expect(fixture.debugElement.query(By.css('.candidate-comparison'))).toBeNull();
  });

  it('does not submit or record an unchanged metadata correction', () => {
    component.editMetadata();

    component.saveMetadata();
    fixture.detectChanges();

    expect(service.updateCandidateMetadata).not.toHaveBeenCalled();
    expect(component.metadataDraft).toBeNull();
    expect(component.notice).toBe('No changes to save.');
    expect(fixture.nativeElement.textContent).toContain('No changes to save.');
  });

  it('does not evaluate without both selections', () => {
    component.selectedCandidateId = null;
    component.evaluate();
    expect(service.evaluate).not.toHaveBeenCalled();
  });

  it('renders all evaluation metrics and explanation', () => {
    service.evaluate.and.returnValue(of(evaluationResponse()));
    component.evaluate();
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent;
    expect(text).toContain('82');
    expect(text).toContain('Skills match');
    expect(text).toContain('AI confidence');
    expect(text).toContain('Strong backend alignment');
  });

  it('renders the current evaluation and then persisted history immediately after its controls', () => {
    service.evaluate.and.returnValue(of(evaluationResponse()));

    component.evaluate();
    fixture.detectChanges();

    const form = fixture.nativeElement.querySelector('.evaluation-form') as HTMLElement;
    const result = fixture.nativeElement.querySelector('.evaluation-result') as HTMLElement;
    const history = fixture.nativeElement.querySelector('.evaluation-history') as HTMLElement;
    const comparison = fixture.nativeElement.querySelector('.candidate-comparison') as HTMLElement;
    expect(form.nextElementSibling).toBe(result);
    expect(result.nextElementSibling).toBe(history);
    expect(history.nextElementSibling).toBe(comparison);
  });

  it('renders persisted evaluation history immediately after the controls when no current result exists', () => {
    component.evaluation = null;
    fixture.detectChanges();

    const form = fixture.nativeElement.querySelector('.evaluation-form') as HTMLElement;
    const history = fixture.nativeElement.querySelector('.evaluation-history') as HTMLElement;
    const comparison = fixture.nativeElement.querySelector('.candidate-comparison') as HTMLElement;
    expect(form.nextElementSibling).toBe(history);
    expect(history.nextElementSibling).toBe(comparison);
  });

  it('renders candidate search immediately before the selected candidate workspace', () => {
    const importPanel = fixture.nativeElement.querySelector('#import-title').closest('.panel') as HTMLElement;
    const search = fixture.nativeElement.querySelector('.candidate-search') as HTMLElement;
    const details = fixture.nativeElement.querySelector('.candidate-details') as HTMLElement;
    const ingestion = fixture.nativeElement.querySelector('.ingestion-history') as HTMLElement;
    const chat = fixture.nativeElement.querySelector('.cv-chat') as HTMLElement;
    const evaluationPanel = fixture.nativeElement.querySelector('#evaluation-title').closest('.panel') as HTMLElement;

    expect(importPanel.compareDocumentPosition(search) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(search.nextElementSibling).toBe(details);
    expect(details.contains(ingestion)).toBeTrue();
    expect(ingestion.compareDocumentPosition(chat) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(details.compareDocumentPosition(evaluationPanel) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('renders current and stale persisted evaluation history', () => {
    const stale = { ...historyItem(), id: 2, current: false, invalidatedAt: '2026-10-23T09:00:00Z' };
    component.evaluationHistory = [historyItem(), stale];
    fixture.detectChanges();

    const text = fixture.nativeElement.textContent;
    expect(text).toContain('Evaluation history');
    expect(text).toContain('Backend Engineer');
    expect(text).toContain('Current');
    expect(text).toContain('Stale');
  });

  it('clears stale evaluation and displays structured provider errors', () => {
    component.evaluation = evaluationResponse();
    service.evaluate.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 502, error: { message: 'Evaluation provider returned invalid JSON' },
    })));
    component.evaluate();
    fixture.detectChanges();
    expect(component.evaluation).toBeNull();
    expect(component.error).toBe('Evaluation provider returned invalid JSON');
  });

  it('does not expose misleading browser status text for unstructured server errors', () => {
    service.evaluate.and.returnValue(throwError(() => new HttpErrorResponse({
      status: 500, statusText: 'OK',
    })));

    component.evaluate();

    expect(component.error).toBe('The service is temporarily unavailable. Please try again later.');
    expect(component.error).not.toContain('500 OK');
  });

  it('confirms and erases a candidate as an administrator', () => {
    service.eraseCandidate.and.returnValue(of(void 0));
    component.evaluation = evaluationResponse();

    component.eraseCandidate();

    fixture.detectChanges();
    const dialog = fixture.nativeElement.querySelector('dialog') as HTMLDialogElement;
    expect(dialog.open).toBeTrue();
    expect(document.activeElement).toBe(dialog.querySelector('button'));
    expect(service.eraseCandidate).not.toHaveBeenCalled();
    dialog.querySelector<HTMLButtonElement>('button:last-child')!.click();
    expect(service.eraseCandidate).toHaveBeenCalledOnceWith(7);
    expect(component.evaluation).toBeNull();
    expect(service.getCandidates).toHaveBeenCalledTimes(2);
  });

  it('does not erase when confirmation is cancelled', () => {
    component.eraseCandidate();
    fixture.detectChanges();
    const dialog = fixture.nativeElement.querySelector('dialog') as HTMLDialogElement;
    dialog.dispatchEvent(new Event('cancel', { cancelable: true }));

    expect(dialog.open).toBeFalse();
    expect(service.eraseCandidate).not.toHaveBeenCalled();
  });

  it('disables candidate erasure while any associated document is under legal hold', () => {
    component.candidateDetails!.documents[0].legalHold = true;
    fixture.detectChanges();

    component.eraseCandidate();

    const eraseButton = fixture.debugElement.queryAll(By.css('button'))
      .find((button) => button.nativeElement.textContent.includes('Erase candidate'))!;
    expect(eraseButton.nativeElement.disabled).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('cannot be erased until all legal holds are released');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('dialog').open).toBeFalse();
    expect(service.eraseCandidate).not.toHaveBeenCalled();
  });

  function importResult(status: CvImportResult['status']): CvImportResult {
    return {
      candidateId: status === 'IMPORTED' || status === 'DUPLICATE' ? 7 : null,
      documentId: 2, originalFilename: `${status}.pdf`, status,
      contentType: 'application/pdf', textLength: 120, warnings: status === 'IMPORTED' ? [] : ['Review outcome'],
    };
  }

  function archiveResult(results: CvImportResult[]): CvArchiveImportResult {
    const count = (status: CvImportResult['status']) => results.filter((item) => item.status === status).length;
    return {
      totalFiles: results.length, imported: count('IMPORTED'), duplicates: count('DUPLICATE'),
      needsReview: count('NEEDS_REVIEW'), skipped: count('SKIPPED'), failed: count('FAILED'), results,
    };
  }

  function evaluationResponse(): EvaluationResponse {
    return {
      explanation: 'Strong backend alignment',
      evaluation: {
        id: 1, candidateId: 7, jobId: 12, skillsMatchScore: 90, experienceRelevanceScore: 8,
        educationFitScore: 7, achievementImpactScore: 8, keywordDensityScore: 75,
        employmentGapScore: 9, readabilityScore: 8, aiConfidenceScore: 88,
        overallFitScore: 82, createdAt: '2026-08-01T00:00:00Z',
      },
    };
  }

  function historyItem(): EvaluationHistoryItem {
    return {
      ...evaluationResponse().evaluation,
      candidateName: 'Ada Lovelace', jobTitle: 'Backend Engineer', aiExplanation: 'Strong backend alignment',
      invalidatedAt: null, current: true,
    };
  }

  function discoveryResponse(message: string, firstId: number, secondId: number): CvChatToolDiscoveryResponse {
    return {
      kind: 'CANDIDATE_CONFIRMATION_REQUIRED',
      message: 'Confirm the candidate cards.',
      candidateScope: {
        message,
        references: [
          { requestedName: 'First', status: 'CHOICES', truncated: false,
            candidates: [{ id: firstId, name: `Candidate ${firstId}`, currentTitle: null }] },
          { requestedName: 'Second', status: 'CHOICES', truncated: false,
            candidates: [{ id: secondId, name: `Candidate ${secondId}`, currentTitle: null }] },
        ],
      },
    };
  }

  function candidateDetails(): CandidateDetails {
    return {
      id: 7, name: 'Ada Lovelace', email: 'ada@example.com', location: 'London', currentTitle: 'Engineer',
      yearsExperience: 5, createdAt: '2026-10-01T00:00:00Z', documents: [{
        id: 2, originalFilename: 'ada.pdf', contentType: 'application/pdf', fileSize: 1024,
        source: 'USER_UPLOAD', status: 'IMPORTED', textLength: 120,
        extractionMethod: 'NATIVE', extractionConfidence: null, extractionPageCount: 0,
        importedAt: '2026-10-01T00:00:00Z',
        reprocessedAt: null,
        originalAvailable: true, storedAt: '2026-10-01T00:00:00Z', retentionUntil: '2027-10-01T00:00:00Z',
        legalHold: false, legalHoldAt: null, downloadAllowed: true, administrationAllowed: true,
      }], revisions: [], correctionAllowed: true,
    };
  }
});
