import { ChangeDetectionStrategy, Component, computed, inject, linkedSignal, signal } from '@angular/core';
import { TranslocoDirective } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';
import { AuthStore } from '../core/auth.store';
import { KnowledgeApi } from '../knowledge/knowledge.api';
import { ManualLabelCatalog } from '../knowledge/manual-label-catalog';
import { workspaceLabelColors, WorkspaceLabelColor } from '../knowledge/knowledge.models';
import { normalizeLabelName, validLabelName } from '../knowledge/manual-label-name';
import { LoadingButton } from '../shared/ui/loading-button';

@Component({
  selector: 'app-workspace-labels-panel',
  imports: [LoadingButton, TranslocoDirective],
  providers: [ManualLabelCatalog],
  templateUrl: './workspace-labels-panel.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkspaceLabelsPanel {
  private readonly auth = inject(AuthStore);
  private readonly api = inject(KnowledgeApi);
  readonly catalog = inject(ManualLabelCatalog);
  readonly workspaceName = computed(() => this.auth.account()?.workspaceName ?? '');
  readonly draft = linkedSignal({
    source: this.auth.sessionVersion,
    computation: () => '',
  });
  readonly message = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): 'saved' | 'failed' | null => null,
  });
  readonly colors = workspaceLabelColors;
  readonly color = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): WorkspaceLabelColor => 'violet',
  });
  readonly busy = signal(false);
  readonly canAdd = computed(() => !this.busy() && validLabelName(normalizeLabelName(this.draft())));

  async add(event: Event) {
    event.preventDefault();
    const workspaceId = this.auth.account()?.workspaceId;
    if (!workspaceId || !this.canAdd()) return;
    const session = this.auth.sessionVersion();
    this.busy.set(true);
    this.message.set(null);
    try {
      await firstValueFrom(
        this.api.createWorkspaceLabel(normalizeLabelName(this.draft()), this.color(), workspaceId),
      );
      if (session === this.auth.sessionVersion()) {
        this.draft.set('');
        this.catalog.reload();
        this.message.set('saved');
      }
    } catch {
      if (session === this.auth.sessionVersion()) this.message.set('failed');
    } finally {
      this.busy.set(false);
    }
  }
}
