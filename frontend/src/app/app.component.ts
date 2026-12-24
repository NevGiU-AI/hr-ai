import { AsyncPipe, NgIf } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { AuthService } from './core/auth/auth.service';

@Component({
  selector: 'app-root',
  imports: [AsyncPipe, NgIf, RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss'
})
export class AppComponent {
  readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  readonly isLoginPage = toSignal(this.router.events.pipe(
    filter(event => event instanceof NavigationEnd),
    map(() => this.router.routerState.snapshot.root.firstChild?.routeConfig?.path === 'login'),
  ), { initialValue: false });
  title = 'HR AI Recruitment';
  readonly menuOpen = signal(false);
  readonly accountOpen = signal(false);

  toggleMenu(): void {
    this.menuOpen.update(open => !open);
    this.accountOpen.set(false);
  }

  closeNavigation(): void {
    this.menuOpen.set(false);
    this.accountOpen.set(false);
  }

  dismissNavigation(event: Event, menuButton: HTMLButtonElement, accountButton: HTMLButtonElement): void {
    // Close the innermost disclosure first so focus never stays inside a hidden panel.
    if (this.accountOpen()) {
      this.accountOpen.set(false);
      accountButton.focus();
    } else if (this.menuOpen() && menuButton.getClientRects().length) {
      this.closeNavigation();
      menuButton.focus();
    } else {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
  }

  logout(): void {
    this.closeNavigation();
    this.auth.logout().subscribe({
      next: () => this.router.navigateByUrl('/login'),
      error: () => this.router.navigateByUrl('/login'),
    });
  }
}
