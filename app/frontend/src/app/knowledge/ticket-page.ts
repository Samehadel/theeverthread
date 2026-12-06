import { AuthStore } from '../core/auth.store';
import { LoadingStatus } from '../shared/ui/loading-status';
import { LoadingButton } from '../shared/ui/loading-button';
import { AttributeCatalogStore } from './attribute-catalog.store';
import { ManualLabelCatalog } from './manual-label-catalog';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  effect,
  untracked,
  inject,
} from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { KnowledgeStore } from './knowledge.store';
import { DetailsView } from './details-view';
import { BrowseStore } from './browse.store';
import { attributeLabels, fullDate } from './knowledge.models';
@Component({
  providers: [KnowledgeStore, ManualLabelCatalog],
  selector: 'app-ticket-page',
  imports: [
    LoadingButton,
    LoadingStatus,
    RouterLink,
    TranslocoDirective,
    DetailsView,
  ],
  templateUrl: './ticket-page.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TicketPage {
  readonly auth = inject(AuthStore);
  readonly updated = history.state?.updated === true;
  readonly store = inject(KnowledgeStore);
  readonly catalog = inject(AttributeCatalogStore);
  readonly manualCatalog = inject(ManualLabelCatalog);
  readonly labels = (ids: string[]) =>
    attributeLabels(ids, this.catalog.labels());
  readonly fullDate = fullDate;
  readonly browse = inject(BrowseStore);
  readonly created = history.state?.created === true;
  readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;
  constructor() {
    this.catalog.refresh();
    this.store.load(this.id);
    effect(() => {
      const ticket = this.store.ticket();
      if (ticket) untracked(() => this.browse.updateTicket(ticket));
    });
    const timer = setInterval(() => {
      if (
        ['PENDING', 'PROCESSING', 'RETRYING'].includes(
          this.store.ticket()?.classificationStatus ?? '',
        )
      )
        this.store.load({ id: this.id, background: true });
    }, 5000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }
}
