import { Component, ElementRef, Injectable, effect, inject, signal, viewChild } from '@angular/core';

interface Confirmation {
  title: string;
  message: string;
  action: string;
  destructive?: boolean;
}

/** Provide per page so navigating away discards any pending action. */
@Injectable()
export class ConfirmationDialog {
  private readonly pending = signal<(Confirmation & { proceed: () => void }) | null>(null);
  readonly request = this.pending.asReadonly();

  open(details: Confirmation, proceed: () => void): void {
    if (!this.pending()) this.pending.set({ ...details, proceed });
  }

  finish(accepted: boolean): void {
    const request = this.pending();
    this.pending.set(null);
    if (accepted) request?.proceed();
  }
}

@Component({
  selector: 'app-confirmation-dialog',
  template: `
    <dialog #dialog class="brand-panel brand-page confirmation-dialog"
            aria-labelledby="confirmation-title" aria-describedby="confirmation-description"
            (cancel)="cancel($event)">
      @if (confirmation.request(); as request) {
        <h2 id="confirmation-title" class="h4">{{ request.title }}</h2>
        <p id="confirmation-description">{{ request.message }}</p>
        <div class="confirmation-actions">
          <button #cancelButton type="button" class="btn btn-outline-secondary" autofocus (click)="finish(false)">Cancel</button>
          <button type="button" class="btn" [class.btn-danger]="request.destructive"
                  [class.btn-primary]="!request.destructive" [class.brand-primary]="!request.destructive"
                  (click)="finish(true)">{{ request.action }}</button>
        </div>
      }
    </dialog>
  `,
  styles: `
    .confirmation-dialog { width: min(30rem, calc(100% - 2rem)); padding: clamp(1rem, 4vw, 1.5rem); color: var(--brand-navy); overflow-wrap: anywhere; }
    .confirmation-dialog::backdrop { background: rgb(23 34 56 / 55%); }
    .confirmation-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: .5rem; }
  `,
})
export class ConfirmationDialogComponent {
  readonly confirmation = inject(ConfirmationDialog);
  private readonly dialog = viewChild<ElementRef<HTMLDialogElement>>('dialog');
  private readonly cancelButton = viewChild<ElementRef<HTMLButtonElement>>('cancelButton');

  constructor() {
    effect(() => {
      const request = this.confirmation.request();
      const dialog = this.dialog()?.nativeElement;
      const cancel = this.cancelButton()?.nativeElement;
      if (request && dialog && cancel && !dialog.open) {
        // showModal makes the background inert and restores focus on close.
        dialog.showModal();
        cancel.focus();
      }
    });
  }

  cancel(event: Event): void {
    event.preventDefault();
    this.finish(false);
  }

  finish(accepted: boolean): void {
    this.dialog()?.nativeElement.close();
    this.confirmation.finish(accepted);
  }
}
