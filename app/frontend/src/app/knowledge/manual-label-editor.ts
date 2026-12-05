import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { TranslocoDirective } from '@jsverse/transloco';
import { ManualLabelCatalog } from './manual-label-catalog';

const labelKey = (name: string) => name.normalize('NFC').trim().toLowerCase();

@Component({
  selector: 'app-manual-label-editor',
  providers: [ManualLabelCatalog],
  imports: [TranslocoDirective],
  templateUrl: './manual-label-editor.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ManualLabelEditor {
  readonly labels = input.required<string[]>();
  readonly disabled = input(false);
  readonly labelsChange = output<string[]>();
  readonly catalog = inject(ManualLabelCatalog);
  readonly draft = signal('');
  readonly maxLabels = 10;
  readonly atLimit = computed(() => this.labels().length >= this.maxLabels);
  readonly choices = computed(() => {
    const selected = new Set(this.labels().map(labelKey));
    return this.catalog.names().filter((label) => !selected.has(labelKey(label)));
  });
  readonly candidate = computed(() => this.draft().normalize('NFC').trim());
  readonly canAdd = computed(() => {
    const name = this.candidate();
    return !this.disabled() && !this.atLimit() && name.length <= 60 &&
      !!name.replace(/[\s\p{Cf}]/gu, '') && !/\p{Cc}/u.test(name) &&
      !this.labels().some((label) => labelKey(label) === labelKey(name));
  });

  addDraft() {
    if (!this.canAdd()) return;
    const name = this.candidate();
    const existing = this.choices().find((label) => labelKey(label) === labelKey(name));
    this.add(existing ?? name);
    this.draft.set('');
  }

  select(select: HTMLSelectElement) {
    if (select.value) this.add(select.value);
    select.value = '';
  }

  remove(label: string) {
    if (!this.disabled()) this.labelsChange.emit(this.labels().filter((name) => name !== label));
  }

  private add(label: string) {
    if (this.disabled() || this.atLimit()) return;
    this.labelsChange.emit([...this.labels(), label]);
  }
}
