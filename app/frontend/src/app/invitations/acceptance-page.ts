import { LoadingStatus } from '../shared/ui/loading-status';
import { LoadingButton } from '../shared/ui/loading-button';
import { IdentityApi } from '../identity/identity.api';
import { firstValueFrom } from 'rxjs';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { AuthStore } from '../core/auth.store';
import { InvitationLink } from './acceptance.api';
import { AcceptanceStore } from './acceptance.store';
import { saveInvitationReturn } from './invitation-return';

@Component({
  selector: 'app-acceptance-page',
  imports: [
    LoadingButton,
    LoadingStatus,
    ReactiveFormsModule,
    RouterLink,
    TranslocoDirective,
  ],
  templateUrl: './acceptance-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AcceptancePage {
  readonly store = inject(AcceptanceStore);
  private readonly api = inject(IdentityApi);
  private readonly destroy = inject(DestroyRef);
  readonly keycloak = signal<boolean | null>(null);
  readonly authModeFailed = signal(false);
  readonly signingIn = signal(false);
  readonly loginError = signal('');
  readonly existingAccount = signal(false);
  readonly auth = inject(AuthStore);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(FormBuilder).nonNullable;
  private link: InvitationLink | null = null;
  readonly invalidLink = signal(false);
  readonly form = this.fb.group({
    fullName: [
      '',
      [
        Validators.required,
        Validators.pattern(/\S/),
        Validators.maxLength(200),
      ],
    ],
    password: [
      '',
      [
        Validators.required,
        Validators.minLength(10),
        Validators.maxLength(128),
        Validators.pattern(
          /^(?=[\s\S]*\p{Lu})(?=[\s\S]*[\p{P}\p{S}])[\s\S]*$/u,
        ),
      ],
    ],
  });

  constructor() {
    this.loadMode();
    this.route.fragment.pipe(takeUntilDestroyed()).subscribe((fragment) => {
      if (fragment === null && this.link) return;
      const match = /^([1-9][0-9]{0,18})\.([A-Za-z0-9_-]{43})$/i.exec(
        fragment ?? '',
      );
      this.link = match ? { id: match[1], token: match[2] } : null;
      this.invalidLink.set(!this.link);
      this.form.reset();
      if (fragment)
        void this.router.navigate([], {
          relativeTo: this.route,
          fragment: undefined,
          replaceUrl: true,
        });
      if (this.link) this.load();
    });
    effect(() => {
      const account = this.store.account();
      if (account) {
        this.auth.setAccount(account);
        void this.router.navigateByUrl('/knowledge');
      }
    });
  }

  load() {
    if (this.link && !this.store.submitting()) this.store.load(this.link);
  }

  loadMode() {
    this.authModeFailed.set(false);
    this.api.authMode().pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: (keycloak) => this.keycloak.set(keycloak),
      error: () => this.authModeFailed.set(true),
    });
  }

  signInWithKeycloak() {
    if (!this.link) return;
    saveInvitationReturn(this.link);
    window.location.assign('/api/auth/login');
  }

  async signIn() {
    const email = this.store.preview()?.email;
    if (!email || this.signingIn()) return;
    this.signingIn.set(true);
    this.loginError.set('');
    try {
      const account = await firstValueFrom(
        this.api.login(email, this.form.controls.password.value),
      );
      this.auth.setAccount(account);
      this.form.controls.password.reset();
    } catch {
      this.loginError.set(
        'Sign in failed. Check your password. For a pending signup, use the same password with Create account and join.',
      );
    } finally {
      this.signingIn.set(false);
    }
  }

  async switchAccount() {
    try {
      if (this.keycloak() && this.link) saveInvitationReturn(this.link);
      await firstValueFrom(this.api.logout());
      this.auth.clear();
      this.existingAccount.set(true);
    } catch {
      this.loginError.set('Unable to sign out. Try again.');
    }
  }

  acceptExisting() {
    if (this.link) this.store.accept({ invitation: this.link });
  }

  submit() {
    this.form.markAllAsTouched();
    if (!this.link || this.form.invalid || this.store.submitting()) return;
    this.store.accept({ invitation: this.link, ...this.form.getRawValue() });
    this.form.controls.password.reset();
  }

  invalid(field: keyof typeof this.form.controls) {
    const control = this.form.controls[field];
    return control.touched && control.invalid;
  }
}
