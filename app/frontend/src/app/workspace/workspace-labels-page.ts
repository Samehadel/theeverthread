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
import { WorkspaceLabel, WorkspaceLabelColor, workspaceLabelColors } from '../knowledge/knowledge.models';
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
  private readonly deleteDialog = viewChild<ElementRef<HTMLDialogElement>>('deleteDialog');
  private readonly savedHeading = viewChild<ElementRef<HTMLElement>>('savedHeading');
  readonly catalog = inject(ManualLabelCatalog);
  readonly workspaceName = computed(() => this.auth.account()?.workspaceName ?? '');
  readonly draft = linkedSignal({ source: this.auth.sessionVersion, computation: () => '' });
  readonly search = linkedSignal({ source: this.auth.sessionVersion, computation: () => '' });
  readonly editing = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): WorkspaceLabel | null => null,
  });
  readonly notice = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): { type: 'saved' | 'updated'; label: string } | { type: 'failed' | 'duplicate' | 'missing' } | null => null,
  });
  readonly removed = linkedSignal({ source: this.auth.sessionVersion, computation: () => '' });
  readonly deleteName = signal('');
  readonly deleteFailed = signal(false);
  readonly deleting = signal(false);
  readonly saving = signal(false);
  readonly busy = computed(() => this.saving() || this.deleting());
  readonly colors = workspaceLabelColors;
  readonly color = linkedSignal({
    source: this.auth.sessionVersion,
    computation: (): WorkspaceLabelColor => 'violet',
  });
  readonly labelName = computed(() => normalizeLabelName(this.draft()));
  readonly duplicate = computed(() => {
    const key = labelKey(this.labelName());
    const current = this.editing();
    if (current && key === labelKey(current.name)) return false;
    return this.catalog.labels().some((label) => labelKey(label.name) === key);
  });
  readonly filtered = computed(() => {
    const query = labelKey(this.search());
    return this.catalog.labels().filter((label) => labelKey(label.name).includes(query));
  });
  readonly canSave = computed(() => !this.busy() && validLabelName(this.labelName()) && !this.duplicate());

  editName(value: string) {
    this.draft.set(value);
    this.notice.set(null);
  }

  focusCreate() {
    if (this.editing()) this.cancelEdit();
    this.nameInput()?.nativeElement.focus();
  }

  editLabel(label: WorkspaceLabel) {
    this.editing.set(label);
    this.draft.set(label.name);
    this.color.set(label.color ?? 'violet');
    this.notice.set(null);
    this.nameInput()?.nativeElement.focus();
  }

  cancelEdit() {
    this.resetForm();
    this.notice.set(null);
  }

  async save(event: Event) {
    event.preventDefault();
    const workspaceId = this.auth.account()?.workspaceId;
    if (!workspaceId || !this.canSave()) return;
    const session = this.auth.sessionVersion();
    const original = this.editing();
    this.saving.set(true);
    this.notice.set(null);
    try {
      const name = this.labelName();
      const color = this.color();
      const saved = await firstValueFrom(original
        ? this.api.updateWorkspaceLabel(original.name, name, color, workspaceId)
        : this.api.createWorkspaceLabel(name, color, workspaceId));
      if (session === this.auth.sessionVersion()) {
        this.resetForm();
        if (!labelKey(saved.name).includes(labelKey(this.search()))) this.search.set('');
        this.catalog.reload();
        this.notice.set({ type: original ? 'updated' : 'saved', label: saved.name });
      }
    } catch (error: unknown) {
      if (session !== this.auth.sessionVersion()) return;
      const code = (error as { error?: { error?: { code?: string } } }).error?.error?.code;
      if (code === 'WORKSPACE_LABEL_NAME_TAKEN') {
        this.catalog.reload();
        this.notice.set({ type: 'duplicate' });
      } else if (code === 'WORKSPACE_LABEL_NOT_FOUND') {
        this.catalog.reload();
        this.notice.set({ type: 'missing' });
      } else {
        this.notice.set({ type: 'failed' });
      }
    } finally {
      this.saving.set(false);
    }
  }

  confirmDelete(name: string) {
    this.deleteName.set(name);
    this.deleteFailed.set(false);
    this.deleteDialog()?.nativeElement.showModal();
  }

  closeDelete() {
    if (!this.deleting()) this.deleteDialog()?.nativeElement.close();
  }

  async deleteLabel() {
    const workspaceId = this.auth.account()?.workspaceId;
    const name = this.deleteName();
    if (!workspaceId || !name || this.busy()) return;
    const session = this.auth.sessionVersion();
    this.deleting.set(true);
    this.deleteFailed.set(false);
    try {
      await firstValueFrom(this.api.deleteWorkspaceLabel(name, workspaceId));
      if (session === this.auth.sessionVersion()) {
        if (this.editing()?.name === name) this.cancelEdit();
        this.catalog.reload();
        this.removed.set(name);
        this.deleteDialog()?.nativeElement.close();
        this.savedHeading()?.nativeElement.focus();
      }
    } catch {
      if (session === this.auth.sessionVersion()) this.deleteFailed.set(true);
    } finally {
      this.deleting.set(false);
    }
  }

  private resetForm() {
    this.editing.set(null);
    this.draft.set('');
    this.color.set('violet');
  }
}
