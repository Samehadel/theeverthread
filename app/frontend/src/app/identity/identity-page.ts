import { LoadingStatus } from '../shared/ui/loading-status';
import { LoadingButton } from '../shared/ui/loading-button';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { IdentityStore } from './identity.store';
import { IdentityApi } from './identity.api';
import { takeInvitationReturn } from '../invitations/invitation-return';
@Component({
  selector: 'app-identity-page',
  imports: [
    LoadingButton,
    LoadingStatus,
    ReactiveFormsModule,
    RouterLink,
    TranslocoDirective,
  ],
  templateUrl: './identity-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class IdentityPage {
  readonly store = inject(IdentityStore);
  private readonly api = inject(IdentityApi);
  private readonly destroy = inject(DestroyRef);
  readonly keycloak = signal<boolean | null>(null);
  readonly authModeFailed = signal(false);
  readonly oidcStatus = inject(ActivatedRoute).snapshot.queryParamMap.get('oidc');
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  readonly mode = this.route.snapshot.data['mode'] as
    'signup' | 'verify' | 'login' | 'workspace';
  readonly isRegistration = this.mode === 'signup';
  readonly socialStatus = this.route.snapshot.queryParamMap.get('social');
  readonly socialMessage = [
    'SIGNUP_REQUIRED',
    'LINK_REQUIRED',
    'PROVIDER_EMAIL_UNVERIFIED',
    'PROVIDER_EMAIL_MISSING',
    'ACCOUNT_INACTIVE',
    'PROVIDER_AUTHENTICATION_FAILED',
    'PROVIDER_UNAVAILABLE',
  ].includes(this.socialStatus ?? '')
    ? 'individual.errors.' + this.socialStatus
    : '';
  private readonly fb = inject(FormBuilder).nonNullable;
  readonly registration = this.fb.group(
    {
      fullName: ['', [Validators.required, Validators.maxLength(200)]],
      email: [
        '',
        [Validators.required, Validators.email, Validators.maxLength(254)],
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
      confirmPassword: ['', Validators.required],
    },
    {
      validators: (form) =>
        form.get('password')?.value === form.get('confirmPassword')?.value
          ? null
          : { passwordMismatch: true },
    },
  );
  readonly loginForm = this.fb.group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', Validators.required],
  });
  readonly resendForm = this.fb.group({
    email: ['', [Validators.required, Validators.email]],
  });
  readonly submitted = signal(false);
  readonly now = signal(Date.now());
  readonly remaining = computed(
    () =>
      Math.max(
        0,
        Math.ceil(
          (Date.parse(this.store.pending()?.resendAvailableAt ?? '') -
            this.now()) /
            1000,
        ),
      ) || 0,
  );
  readonly deliveryMessage = computed(() => {
    switch (this.store.pending()?.deliveryStatus) {
      case 'PROVIDER_ACCEPTED':
        return 'identity.pending';
      case 'DELIVERED':
        return 'identity.delivered';
      case 'UNKNOWN':
        return 'identity.deliveryUnknown';
      case 'FAILED':
        return 'identity.failedDelivery';
      case 'CANCELLED':
        return 'identity.deliveryCancelled';
      default:
        return 'identity.queued';
    }
  });
  readonly deliveryInProgress = computed(
    () => this.store.pending()?.deliveryStatus === 'PENDING',
  );
  private verification: { id: string; token: string } | null = null;
  readonly invalidFragment = signal(false);
  constructor() {
    this.store.clear();
    if (this.mode === 'login' || this.isRegistration) this.loadMode();
    if (this.mode === 'workspace') this.store.run({ kind: 'current' });
    if (this.mode === 'verify') {
      this.route.fragment.pipe(takeUntilDestroyed()).subscribe((fragment) => {
        // Removing the credential from history must not discard the in-memory link.
        if (fragment === null) {
          if (!this.verification) this.invalidFragment.set(true);
          return;
        }

        this.store.clear();
        const match = /^([1-9][0-9]{0,18})\.([A-Za-z0-9_-]{43})$/i.exec(
          fragment,
        );
        this.verification = match ? { id: match[1], token: match[2] } : null;
        this.invalidFragment.set(!match);

        // Observe replacement links even when Angular reuses this page for a fragment navigation.
        // Complete verification through the CSRF-protected API after reading the link.
        void this.router.navigate([], {
          relativeTo: this.route,
          fragment: undefined,
          replaceUrl: true,
        });
        if (this.verification) this.verify();
      });
    }
    const timer = setInterval(() => this.now.set(Date.now()), 1000);
    const deliveryTimer = setInterval(() => {
      const pending = this.store.pending();
      if (
        pending &&
        (this.deliveryInProgress() ||
          pending.deliveryStatus === 'PROVIDER_ACCEPTED')
      )
        this.store.refreshDelivery(pending.email);
    }, 5000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(timer);
      clearInterval(deliveryTimer);
    });
    effect(() => {
      if (this.mode === 'verify' && this.store.verified())
        void this.router.navigateByUrl('/knowledge', { replaceUrl: true });
      if (
        this.mode === 'login' &&
        this.store.account() &&
        (this.socialStatus !== 'LINK_REQUIRED' || this.store.loginSucceeded())
      ) {
        void this.router.navigateByUrl(
          this.socialStatus === 'LINK_REQUIRED'
            ? '/link-account'
            : this.oidcStatus === 'success' ? takeInvitationReturn() ?? '/knowledge' : '/knowledge',
        );
      }
      if (
        this.mode === 'workspace' &&
        this.store.account() &&
        !this.store.account()?.workspaceId
      ) {
        void this.router.navigateByUrl('/knowledge', { replaceUrl: true });
      }
      if (this.mode === 'workspace' && this.store.signedOut())
        void this.router.navigateByUrl('/login');
    });
  }
  loadMode() {
    this.authModeFailed.set(false);
    this.api.authMode().pipe(takeUntilDestroyed(this.destroy)).subscribe({
      next: (keycloak) => this.keycloak.set(keycloak),
      error: () => this.authModeFailed.set(true),
    });
  }

  register() {
    this.submitted.set(true);
    this.registration.markAllAsTouched();
    if (this.registration.invalid) return;
    const { fullName, email, password } = this.registration.getRawValue();
    const body = { fullName, email, password };
    this.resendForm.controls.email.setValue(body.email);
    this.store.run({ kind: 'register', body });
    this.registration.controls.password.reset();
    this.registration.controls.confirmPassword.reset();
  }
  login() {
    this.submitted.set(true);
    this.loginForm.markAllAsTouched();
    if (this.loginForm.invalid) return;
    const { email, password } = this.loginForm.getRawValue();
    this.store.run({ kind: 'login', email, password });
    this.loginForm.controls.password.reset();
  }
  resend() {
    if (this.store.busy() || this.remaining() > 0 || this.deliveryInProgress())
      return;
    const pending = this.store.pending();
    if (pending) {
      this.store.run({ kind: 'resend', email: pending.email });
      return;
    }
    this.resendForm.markAllAsTouched();
    if (this.resendForm.valid)
      this.store.run({
        kind: 'resend',
        email: this.resendForm.getRawValue().email,
      });
  }
  verify() {
    if (this.verification)
      this.store.run({ kind: 'verify', ...this.verification });
  }
  invalid(field: keyof typeof this.registration.controls) {
    const control = this.registration.controls[field];
    return (
      control.touched &&
      (control.invalid ||
        (field === 'confirmPassword' &&
          this.registration.hasError('passwordMismatch')))
    );
  }
  loginInvalid(field: keyof typeof this.loginForm.controls) {
    const control = this.loginForm.controls[field];
    return control.invalid && control.touched;
  }
  fieldError(field: keyof typeof this.registration.controls) {
    const control = this.registration.controls[field];
    if (control.hasError('required')) return 'identity.errors.' + field;
    if (field === 'confirmPassword') return 'identity.passwordMismatch';
    if (field === 'email') return 'identity.emailError';
    if (field === 'password') return 'identity.passwordHint';
    return 'identity.tooLong';
  }
}
