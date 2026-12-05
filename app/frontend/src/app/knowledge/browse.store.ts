import { effect, inject } from '@angular/core';
import {
  patchState,
  signalStore,
  withHooks,
  withMethods,
  withState,
} from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { catchError, EMPTY, pipe, switchMap, tap } from 'rxjs';
import { AuthStore } from '../core/auth.store';
import { KnowledgeApi } from './knowledge.api';
import { Ticket, TicketSummary } from './knowledge.models';
import { labelKey } from './manual-label-name';

const initialState = {
  items: [] as TicketSummary[],
  mode: 'search' as 'search' | 'ask',
  query: '',
  detailsType: '',
  label: '',
  nextCursor: null as string | null,
  initialized: false,
  loading: false,
  error: false,
  denied: false,
  scroll: 0,
  sessionVersion: -1,
};
/** Session-lived browsing state. Membership is revalidated by the route guard on every entry. */
export const BrowseStore = signalStore(
  { providedIn: 'root' },
  withState(initialState),
  withMethods((store, api = inject(KnowledgeApi), auth = inject(AuthStore)) => {
    let generation = 0;
    let retryAppend = false;
    function clear() {
      generation++;
      retryAppend = false;
      patchState(store, {
        ...initialState,
        sessionVersion: auth.sessionVersion(),
      });
    }
    function ensureSession() {
      if (store.sessionVersion() !== auth.sessionVersion()) clear();
    }
    const request = rxMethod<{ append: boolean; generation: number }>(
      pipe(
        switchMap((operation) => {
          retryAppend = operation.append;
          const version = auth.sessionVersion();
          patchState(store, { loading: true, error: false, denied: false });
          return api
            .browse(
              store.detailsType(),
              operation.append ? store.nextCursor() : null,
              store.query(),
              store.label(),
            )
            .pipe(
              tap((page) => {
                if (
                  operation.generation !== generation ||
                  version !== auth.sessionVersion()
                )
                  return;
                const prior = operation.append ? store.items() : [];
                const existingIds = new Set(prior.map((item) => item.id));
                patchState(store, {
                  items: [
                    ...prior,
                    ...page.items.filter((item) => !existingIds.has(item.id)),
                  ],
                  nextCursor: page.nextCursor,
                  initialized: true,
                  loading: false,
                });
              }),
              catchError((error) => {
                if (
                  operation.generation !== generation ||
                  version !== auth.sessionVersion()
                )
                  return EMPTY;
                const denied = [401, 403, 404].includes(error.status);
                if (denied) clear();
                patchState(store, { error: true, denied, loading: false });
                return EMPTY;
              }),
            );
        }),
      ),
    );
    function refresh(type?: string, query?: string, label?: string) {
      ensureSession();
      type ??= store.detailsType();
      query ??= store.query();
      label ??= store.label();
      generation++;
      const changed = type !== store.detailsType() || query !== store.query() || label !== store.label();
      patchState(store, {
        detailsType: type,
        query,
        label,
        scroll: 0,
        ...(changed ? { items: [], nextCursor: null, initialized: false } : {}),
      });
      request({ append: false, generation });
    }
    return {
      clear,
      ensureSession,
      refresh,
      invalidate() {
        ensureSession();
        generation++;
        patchState(store, { items: [], nextCursor: null, initialized: false, loading: false, scroll: 0 });
      },
      enter() {
        ensureSession();
        if (
          store.mode() === 'search' &&
          !store.initialized() &&
          !store.loading()
        )
          refresh();
      },
      setMode(mode: 'search' | 'ask') {
        ensureSession();
        patchState(store, { mode });
        if (mode === 'search' && !store.initialized() && !store.loading())
          refresh();
      },
      retry() {
        ensureSession();
        if (!store.loading()) request({ append: retryAppend, generation });
      },
      more() {
        ensureSession();
        if (store.loading()) return;
        if (store.initialized() && !store.nextCursor()) return;
        request({ append: store.initialized(), generation });
      },
      rememberScroll(scroll: number) {
        patchState(store, { scroll });
      },
      updateTicket(ticket: Ticket) {
        ensureSession();
        // Ranked excerpts and ordering are snapshots of the server's search index.
        if (store.query()) return;
        patchState(store, {
          items: store
            .items()
            .filter(
              (item) =>
                item.id !== ticket.id ||
                ((!store.detailsType() || store.detailsType() === ticket.content.template) &&
                  (!store.label() || ticket.manualLabels?.some(
                    (label) => labelKey(label) === labelKey(store.label()),
                  ))),
            )
            .map((item) =>
              item.id === ticket.id
                ? {
                    ...item,
                    title: ticket.content.title,
                    capturePreview:
                      ticket.content.capture == null
                        ? null
                        : [...ticket.content.capture].slice(0, 280).join(''),
                    detailsType: ticket.content.template,
                    classificationStatus: ticket.classificationStatus,
                    attributes: ticket.attributes,
                    manualLabels: ticket.manualLabels,
                  }
                : item,
            ),
        });
      },
    };
  }),
  withHooks({
    onInit(store) {
      const auth = inject(AuthStore);
      effect(() => {
        auth.sessionVersion();
        store.ensureSession();
      });
    },
  }),
);
