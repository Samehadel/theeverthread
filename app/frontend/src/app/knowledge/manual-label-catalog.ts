import { computed, inject, Injectable, resource, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { AuthStore } from '../core/auth.store';
import { KnowledgeApi } from './knowledge.api';

/** Route-scoped catalog. A workspace change discards both the current list and in-flight results. */
@Injectable()
export class ManualLabelCatalog {
  private readonly auth = inject(AuthStore);
  private readonly api = inject(KnowledgeApi);
  private readonly assigned = signal(false);
  private readonly revision = signal(0);
  private readonly catalog = resource({
    params: () => {
      const workspaceId = this.auth.account()?.workspaceId;
      return workspaceId
        ? {
            workspaceId,
            session: this.auth.sessionVersion(),
            revision: this.revision(),
            assigned: this.assigned(),
          }
        : undefined;
    },
    loader: ({ params }) => firstValueFrom(this.api.manualLabels(params.assigned)),
  });
  readonly names = computed(() => this.catalog.hasValue() ? this.catalog.value() : []);
  readonly loading = this.catalog.isLoading;
  readonly failed = computed(() => this.catalog.status() === 'error');

  useAssignedLabels() {
    this.assigned.set(true);
  }

  reload() {
    this.revision.update((revision) => revision + 1);
  }
}
