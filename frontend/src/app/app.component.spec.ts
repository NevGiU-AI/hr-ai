import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { AppComponent } from './app.component';
import { provideRouter, Router } from '@angular/router';
import { BehaviorSubject, of } from 'rxjs';
import { AuthUser } from './core/auth/auth.models';
import { AuthService } from './core/auth/auth.service';

@Component({ template: '' })
class TestRouteComponent {}

describe('AppComponent', () => {
  const user: AuthUser = { id: 1, email: 'admin@example.com', organizationId: 'default', roles: ['ADMIN'] };
  const auth = {
    user$: new BehaviorSubject<AuthUser | null>(user),
    logout: jasmine.createSpy('logout').and.returnValue(of(void 0)),
  };

  beforeEach(async () => {
    auth.user$.next(user);
    auth.logout.calls.reset();
    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [provideRouter([
        { path: 'login', component: TestRouteComponent },
        { path: 'dashboard', component: TestRouteComponent },
      ]), { provide: AuthService, useValue: auth }],
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it(`should have the application title`, () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app.title).toEqual('HR AI Recruitment');
  });

  it('shows account administration and security events in the navigation for administrators', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const links = Array.from(fixture.nativeElement.querySelectorAll('nav a')) as HTMLAnchorElement[];
    expect(links.map((link) => link.textContent?.trim())).toEqual([
      'Generate job', 'Approved jobs', 'CVs & Evaluation', 'Dashboard', 'CV chat', 'Change password', 'Users', 'Security events',
    ]);
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/jobs/job-offer', '/jobs/job-listing', '/candidates/import', '/dashboard', '/chat', '/account/password', '/admin/users', '/admin/security-events',
    ]);
  });

  it('hides account administration from non-administrators', () => {
    auth.user$.next({ ...user, roles: ['RECRUITER'] });
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const links = Array.from(fixture.nativeElement.querySelectorAll('nav a')) as HTMLAnchorElement[];
    expect(links.map((link) => link.textContent?.trim())).not.toContain('Users');
    expect(links.map((link) => link.textContent?.trim())).not.toContain('Security events');
  });

  it('renders the NevGiu logo as the accessible home link', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const brand = fixture.nativeElement.querySelector('a.brand') as HTMLAnchorElement;
    const logo = brand.querySelector('img') as HTMLImageElement;
    expect(brand.getAttribute('aria-label')).toBe('NevGiu HR AI Recruitment home');
    expect(brand.getAttribute('href')).toBe('/jobs/job-offer');
    expect(logo.getAttribute('src')).toBe('/nevgiu_logo.png');
    expect(logo.getAttribute('alt')).toBe('NevGiu');
    expect(brand.textContent).toContain('HR AI Recruitment');
  });

  it('discloses account actions on request and restores focus on Escape', () => {
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    const menu: HTMLButtonElement = fixture.nativeElement.querySelector('.nav-toggle');
    const account: HTMLButtonElement = fixture.nativeElement.querySelector('[aria-controls="account-actions"]');
    const panel: HTMLElement = fixture.nativeElement.querySelector('#account-actions');
    expect(panel.hidden).toBeTrue();
    menu.click();
    account.click();
    fixture.detectChanges();
    expect(menu.getAttribute('aria-expanded')).toBe('true');
    expect(account.getAttribute('aria-expanded')).toBe('true');
    expect(panel.hidden).toBeFalse();
    expect(panel.textContent).toContain(user.email);

    panel.querySelector('a')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();
    expect(panel.hidden).toBeTrue();
    expect(account.getAttribute('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(account);
  });

  it('does not render navigation disclosures for a signed-out visitor', () => {
    auth.user$.next(null);
    const fixture = TestBed.createComponent(AppComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('nav, .nav-toggle')).toBeNull();
    expect(fixture.nativeElement.querySelector('.app-header--signed-out')).not.toBeNull();

    auth.user$.next(user);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.app-header--signed-out')).toBeNull();
  });

  it('omits the header on login and restores it on app routes', async () => {
    const fixture = TestBed.createComponent(AppComponent);
    const router = TestBed.inject(Router);
    fixture.detectChanges();

    await router.navigateByUrl('/login?returnUrl=%2Fdashboard');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.app-header')).toBeNull();

    await router.navigateByUrl('/dashboard');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.app-header nav')).not.toBeNull();
  });

});
