import { AnswerMarkup } from './answer-markup';
import { LoadingStatus } from '../shared/ui/loading-status';
import { LoadingButton } from '../shared/ui/loading-button';
import { ManualLabelCatalog } from './manual-label-catalog';
import { AttributeCatalogStore } from './attribute-catalog.store';
import { AuthStore } from '../core/auth.store';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  inject,
  linkedSignal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { NavigationStart, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslocoDirective } from '@jsverse/transloco';
import { BrowseStore } from './browse.store';
import { AskStore } from './ask.store';
import { attributeLabels, fullDate, templates } from './knowledge.models';

@Component({
  selector: 'app-browse-page',
  providers: [ManualLabelCatalog],
  imports: [
    AnswerMarkup,
    LoadingButton,
    LoadingStatus,
    DatePipe,
    FormsModule,
    RouterLink,
    TranslocoDirective,
  ],
  templateUrl: './browse-page.html',
  styleUrl: './browse-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BrowsePage {
  readonly auth = inject(AuthStore);
  readonly store = inject(BrowseStore);
  readonly askStore = inject(AskStore);
  readonly searchDraft = linkedSignal(() =>
    this.auth.sessionVersion() === this.store.sessionVersion()
      ? this.store.query()
      : '',
  );
  readonly questionDraft = linkedSignal(() =>
    this.auth.sessionVersion() === this.askStore.sessionVersion()
      ? this.askStore.question()
      : '',
  );
  readonly templates = templates;
  readonly manualCatalog = inject(ManualLabelCatalog);
  readonly catalog = inject(AttributeCatalogStore);
  readonly labels = (ids: string[]) =>
    attributeLabels(ids, this.catalog.labels());
  readonly fullDate = fullDate;
  constructor() {
    this.catalog.refresh();
    this.manualCatalog.useAssignedLabels();
    this.store.enter();
    this.askStore.ensureSession();
    const position = this.store.scroll();
    afterNextRender(() =>
      window.scrollTo({ top: position, behavior: 'instant' }),
    );
    inject(Router)
      .events.pipe(takeUntilDestroyed())
      .subscribe((event) => {
        if (event instanceof NavigationStart)
          this.store.rememberScroll(window.scrollY);
      });
  }
  search(query = this.searchDraft()) {
    const terms = query.trim();
    if (terms.length > 200) return;
    this.searchDraft.set(terms);
    this.store.refresh(this.store.detailsType(), terms);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
  ask(question = this.questionDraft()) {
    const text = question.trim();
    if (!text || text.length > 1000) return;
    this.questionDraft.set(text);
    this.askStore.ask(text);
  }
  selectType(type: string) {
    this.store.refresh(type);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
  selectLabel(label: string) {
    this.store.refresh(undefined, undefined, label);
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
  clearFilters() {
    this.store.refresh('', undefined, '');
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
  refresh() {
    this.catalog.refresh();
    this.manualCatalog.reload();
    this.store.refresh();
    window.scrollTo({ top: 0, behavior: 'instant' });
  }
}
