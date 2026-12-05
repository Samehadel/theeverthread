import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  linkedSignal,
  signal,
  viewChild,
} from '@angular/core';
import { TranslocoDirective } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';
import { AuthStore } from '../core/auth.store';
import { KnowledgeApi } from '../knowledge/knowledge.api';
import { ManualLabelCatalog } from '../knowledge/manual-label-catalog';
import { WorkspaceLabelColor, workspaceLabelColors } from '../knowledge/knowledge.models';
import { labelKey, normalizeLabelName, validLabelName } from '../knowledge/manual-label-name';
import { LoadingButton } from '../shared/ui/loading-button';
import { LoadingStatus } from '../shared/ui/loading-status';

@Component({
  selector: 'app-workspace-labels-page',
  imports: [LoadingButton, LoadingStatus, TranslocoDirective],
  providers: [ManualLabelCatalog],
  templateUrl: './workspace-labels-page.html',
  styleUrl: './workspace-labels-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkspaceLabelsPage {
  private readonly auth = inject(AuthStore);
  private readonly api = inject(KnowledgeApi);
  private readonly nameInput = viewChild<ElementRef<HTMLInputElement>>('name');
  readonly catalog = inject(ManualLabelCatalog);
  readonly workspaceName = computed(() => this.auth.account()?.workspaceName ?? '');
  readonly draft = linkedSignal({ source: this.auth.sessionVersion, computation: () => '' });
  readonly search = linkedSignal({ source: this.auth.sessionVersion, computation: () => '' });
  readonly notice = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): { saved: string } | { failed: true } | null => null,
  });
  readonly colors = workspaceLabelColors;
  readonly color = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): WorkspaceLabelColor => 'violet',
  });
  readonly busy = signal(false);
  readonly labelName = computed(() => normalizeLabelName(this.draft()));
  readonly duplicate = computed(() => {
    const key = labelKey(this.labelName());
    return this.catalog.labels().some((label) => labelKey(label.name) === key);
  });
  readonly filtered = computed(() => {
    const query = labelKey(this.search());
    return this.catalog.labels().filter((label) => labelKey(label.name).includes(query));
  });
  readonly canAdd = computed(() => !this.busy() && validLabelName(this.labelName()) && !this.duplicate());

  editName(value: string) {
    this.draft.set(value);
    this.notice.set(null);
  }

  focusCreate() {
    this.nameInput()?.nativeElement.focus();
  }

  async add(event: Event) {
    event.preventDefault();
    const workspaceId = this.auth.account()?.workspaceId;
    if (!workspaceId || !this.canAdd()) return;
    const session = this.auth.sessionVersion();
    this.busy.set(true);
    this.notice.set(null);
    try {
      const saved = await firstValueFrom(this.api.createWorkspaceLabel(this.labelName(), this.color(), workspaceId));
      if (session === this.auth.sessionVersion()) {
        this.draft.set('');
        if (!labelKey(saved.name).includes(labelKey(this.search()))) this.search.set('');
        this.catalog.reload();
        this.notice.set({ saved: saved.name });
      }
    } catch {
      if (session === this.auth.sessionVersion()) this.notice.set({ failed: true });
    } finally {
      this.busy.set(false);
    }
  }
}
