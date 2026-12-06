import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { finalize, switchMap } from 'rxjs';
import { SessionRefresh } from '../core/session-refresh.interceptor';
import { LoadingButton } from '../shared/ui/loading-button';
import { LoadingStatus } from '../shared/ui/loading-status';
import { DetailsView } from './details-view';
import { TicketContent } from './knowledge.models';

interface ChatReview {
  workspaceName: string;
  workspaceId: string;
  draft: { content: TicketContent; manualLabels: string[] } | null;
  ticketUrl: string | null;
}

@Component({
  selector: 'app-chat-review-page',
  imports: [DetailsView, LoadingButton, LoadingStatus, RouterLink, TranslocoDirective],
  templateUrl: './chat-review-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ChatReviewPage {
  private readonly http = inject(HttpClient);
  private readonly sessions = inject(SessionRefresh);
  private readonly destroy = inject(DestroyRef);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;
  private readonly endpoint = '/api/knowledge/chat-reviews/' + encodeURIComponent(this.id);
  readonly review = signal<ChatReview | null>(null);
  readonly loading = signal(false);
  readonly publishing = signal(false);
  readonly published = signal<string | null>(null);
  readonly error = signal<string | null>(null);

  constructor() {
    this.load();
  }

  load() {
    this.loading.set(true);
    this.error.set(null);
    this.http
      .get<{ data: ChatReview }>(this.endpoint)
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false)))
      .subscribe({
        next: ({ data }) => {
          this.review.set(data);
          this.published.set(data.ticketUrl);
        },
        error: (error: HttpErrorResponse) => this.showError(error),
      });
  }

  publish() {
    if (this.publishing() || this.published() || !this.review()?.draft) return;
    this.publishing.set(true);
    this.error.set(null);
    this.sessions.csrf().pipe(
      switchMap(({ headerName, token }) =>
        this.http.post<{ data: { url: string } }>(this.endpoint + '/publish', {}, {
          headers: { [headerName]: token },
        }),
      ),
      takeUntilDestroyed(this.destroy),
      finalize(() => this.publishing.set(false)),
    ).subscribe({
      next: ({ data }) => this.published.set(data.url),
      error: (error: HttpErrorResponse) => this.showError(error),
    });
  }

  private showError(error: HttpErrorResponse) {
    switch (error.status) {
      case 403:
        this.error.set('knowledge.chatReview.accessDenied');
        break;
      case 404:
        this.error.set('knowledge.chatReview.unavailable');
        break;
      case 410:
        this.review.set(null);
        this.error.set('knowledge.chatReview.expired');
        break;
      case 400:
        this.error.set('knowledge.chatReview.invalid');
        break;
      case 409:
        this.error.set('knowledge.chatReview.conflict');
        break;
      default:
        this.error.set('knowledge.chatReview.error');
    }
  }
}
