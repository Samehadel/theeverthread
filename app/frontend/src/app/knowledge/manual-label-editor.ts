import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  model,
  signal,
  viewChild,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslocoDirective } from '@jsverse/transloco';
import { WorkspaceLabel } from './knowledge.models';
import { ManualLabelCatalog } from './manual-label-catalog';
import { labelKey, normalizeLabelName, validLabelName } from './manual-label-name';

interface LabelOption extends WorkspaceLabel {
  ticketOnly?: boolean;
}

@Component({
  selector: 'app-manual-label-editor',
  providers: [ManualLabelCatalog],
  imports: [RouterLink, TranslocoDirective],
  templateUrl: './manual-label-editor.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ManualLabelEditor {
  readonly labels = model.required<string[]>();
  readonly disabled = input(false);
  readonly catalog = inject(ManualLabelCatalog);
  readonly draft = signal('');
  private readonly focused = signal(false);
  readonly activeIndex = signal(-1);
  readonly above = signal(false);
  readonly menuHeight = signal(272);
  private readonly labelInput = viewChild<ElementRef<HTMLInputElement>>('labelInput');
  readonly atLimit = computed(() => this.labels().length >= 10);
  readonly open = computed(() => this.focused() && !this.disabled() && !this.atLimit());
  readonly candidate = computed(() => normalizeLabelName(this.draft()));
  private readonly candidateKey = computed(() => labelKey(this.candidate()));
  private readonly selectedKeys = computed(() => new Set(this.labels().map(labelKey)));
  private readonly exact = computed(() =>
    this.catalog.labels().find((label) => labelKey(label.name) === this.candidateKey()),
  );
  readonly duplicate = computed(() => this.selectedKeys().has(this.candidateKey()));
  readonly invalid = computed(() => !!this.candidate() && !validLabelName(this.candidate()));
  readonly options = computed(() => {
    const key = this.candidateKey();
    const matches: LabelOption[] = this.catalog.labels().filter((label) => {
      const name = labelKey(label.name);
      return !this.selectedKeys().has(name) && name.includes(key);
    });
    if (key && !this.exact() && !this.duplicate() && !this.invalid()) {
      matches.push({ name: this.candidate(), color: null, ticketOnly: true });
    }
    return matches;
  });
  readonly activeOptionId = computed(() =>
    this.open() && this.options()[this.activeIndex()] ? this.optionId(this.activeIndex()) : null,
  );

  optionId(index: number) {
    return `manual-label-option-${index}`;
  }

  show() {
    const element = this.labelInput()?.nativeElement;
    if (!this.focused() && element) {
      const bounds = element.getBoundingClientRect();
      const viewport = element.ownerDocument.defaultView?.visualViewport;
      const top = viewport?.offsetTop ?? 0;
      const height = viewport?.height ?? element.ownerDocument.documentElement.clientHeight;
      const above = bounds.top - top;
      const below = top + height - bounds.bottom;
      const opensAbove = below < 200 && above > below;
      this.above.set(opensAbove);
      this.menuHeight.set(Math.max(56, Math.min(272, (opensAbove ? above : below) - 12)));
    }
    this.focused.set(true);
  }

  close() {
    this.focused.set(false);
    this.activeIndex.set(-1);
  }

  type(value: string) {
    this.draft.set(value);
    this.activeIndex.set(-1);
    this.show();
  }

  onKeydown(event: KeyboardEvent) {
    if (event.isComposing) return;
    switch (event.key) {
      case 'ArrowDown':
      case 'ArrowUp':
        this.move(event);
        break;
      case 'Escape':
        if (this.open()) {
          event.preventDefault();
          this.close();
        }
        break;
      case 'Enter':
        if (this.open() || this.candidate()) {
          event.preventDefault();
          const option = this.open() ? this.options()[this.activeIndex()] : undefined;
          if (option) this.pick(option);
          else this.applyDraft();
        }
        break;
    }
  }

  applyDraft(): boolean {
    if (!this.candidate()) return true;
    if (this.duplicate()) {
      this.draft.set('');
      return true;
    }
    if (this.disabled() || this.atLimit() || this.invalid()) {
      this.labelInput()?.nativeElement.focus();
      return false;
    }
    this.add(this.exact()?.name ?? this.candidate());
    this.close();
    return true;
  }

  pick(option: LabelOption) {
    if (this.disabled() || this.atLimit()) return;
    this.add(option.name);
    if (option.ticketOnly || this.atLimit() || !this.options().length) this.close();
  }

  remove(label: string) {
    if (!this.disabled()) this.labels.update((labels) => labels.filter((name) => name !== label));
  }

  private add(name: string) {
    this.labels.update((labels) => [...labels, name]);
    this.draft.set('');
    this.activeIndex.set(-1);
  }

  private move(event: KeyboardEvent) {
    if (this.atLimit()) return;
    event.preventDefault();
    this.show();
    const count = this.options().length;
    if (!count) return;
    const current = this.activeIndex();
    const next = event.key === 'ArrowDown'
      ? (current + 1) % count
      : (current <= 0 ? count - 1 : current - 1);
    this.activeIndex.set(next);
    const document = this.labelInput()?.nativeElement.ownerDocument;
    requestAnimationFrame(() => {
      const option = document?.getElementById(this.optionId(next));
      const menu = option?.parentElement;
      if (!option || !menu) return;
      if (option.offsetTop < menu.scrollTop) {
        menu.scrollTop = option.offsetTop;
      } else if (option.offsetTop + option.offsetHeight > menu.scrollTop + menu.clientHeight) {
        menu.scrollTop = option.offsetTop + option.offsetHeight - menu.clientHeight;
      }
    });
  }
}
