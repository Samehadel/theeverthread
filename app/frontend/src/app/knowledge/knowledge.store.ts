import { inject } from '@angular/core';
import { patchState, signalStore, withMethods, withState } from '@ngrx/signals';
import { rxMethod } from '@ngrx/signals/rxjs-interop';
import { catchError, EMPTY, exhaustMap, pipe, tap } from 'rxjs';
import { KnowledgeApi } from './knowledge.api';
import {
  Refinement,
  RefinementField,
  RefinementMode,
  Ticket,
  TicketContent,
} from './knowledge.models';
export const KnowledgeStore = signalStore(
  withState({
    ticket: null as Ticket | null,
    suggestion: null as Refinement | null,
    saved: false,
    busy: false,
    uncertain: false,
    refining: false,
    loading: false,
    error: '',
    refinementError: '',
  }),
  withMethods((store, api = inject(KnowledgeApi)) => {
    const message = (e: any) =>
      e?.error?.error?.message ?? 'knowledge.unavailable';
    const publish = rxMethod<{
      id: string;
      content: TicketContent;
      workspaceId: string;
      manualLabels?: string[];
    }>(
      pipe(
        exhaustMap(({ id, content, workspaceId, manualLabels }) => {
          patchState(store, { busy: true, error: '' });
          return api.create(id, content, workspaceId, manualLabels).pipe(
            tap((ticket) =>
              patchState(store, { ticket, busy: false, uncertain: false }),
            ),
            catchError((e) => {
              patchState(store, {
                busy: false,
                uncertain:
                  !e?.status || e.status >= 500 || e.name === 'TimeoutError',
                error: message(e),
              });
              return EMPTY;
            }),
          );
        }),
      ),
    );
    const update = rxMethod<{
      id: string;
      version: number;
      content: TicketContent;
      workspaceId: string;
      manualLabels?: string[];
    }>(
      pipe(
        exhaustMap(({ id, version, content, workspaceId, manualLabels }) => {
          patchState(store, { busy: true, error: '', saved: false });
          return api.update(id, version, content, workspaceId, manualLabels).pipe(
            tap((ticket) =>
              patchState(store, {
                ticket,
                busy: false,
                uncertain: false,
                saved: true,
              }),
            ),
            catchError((error) => {
              patchState(store, {
                busy: false,
                uncertain:
                  !error?.status ||
                  error.status >= 500 ||
                  error.name === 'TimeoutError',
                error: message(error),
              });
              return EMPTY;
            }),
          );
        }),
      ),
    );
    const refine = rxMethod<{
      content: TicketContent;
      field: RefinementField;
      mode: RefinementMode;
      workspaceId: string;
    }>(
      pipe(
        exhaustMap(({ content, field, workspaceId, mode }) => {
          patchState(store, {
            refining: true,
            refinementError: '',
            suggestion: null,
          });
          return api.refine(content, field, workspaceId, mode).pipe(
            tap((suggestion) =>
              patchState(store, { suggestion, refining: false }),
            ),
            catchError((e) => {
              patchState(store, {
                refining: false,
                refinementError: message(e),
              });
              return EMPTY;
            }),
          );
        }),
      ),
    );
    const load = rxMethod<string | { id: string; background: boolean }>(
      pipe(
        exhaustMap((request) => {
          const id = typeof request === 'string' ? request : request.id;
          const background =
            typeof request === 'string' ? false : request.background;
          patchState(store, { loading: true, error: '' });
          return api.get(id, background).pipe(
            tap((ticket) => patchState(store, { ticket, loading: false })),
            catchError((e) => {
              patchState(store, {
                loading: false,
                error: message(e),
                ...([401, 403, 404].includes(e?.status)
                  ? { ticket: null }
                  : {}),
              });
              return EMPTY;
            }),
          );
        }),
      ),
    );
    return {
      publish,
      update,
      refine,
      load,
      discard: () =>
        patchState(store, { suggestion: null, refinementError: '' }),
    };
  }),
);
