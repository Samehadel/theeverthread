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
import { AskResult } from './knowledge.models';

const initialState = {
  question: '',
  partial: '',
  result: null as AskResult | null,
  loading: false,
  error: null as 'failed' | 'denied' | null,
  sessionVersion: -1,
};

export const AskStore = signalStore(
  { providedIn: 'root' },
  withState(initialState),
  withMethods((store, api = inject(KnowledgeApi), auth = inject(AuthStore)) => {
    const request = rxMethod<string | null>(
      pipe(
        switchMap((question) => {
          if (question === null) return EMPTY;
          const workspaceId = auth.account()?.workspaceId;
          if (!workspaceId) return EMPTY;
          const version = auth.sessionVersion();
          patchState(store, {
            question,
            result: null,
            partial: '',
            loading: true,
            error: null,
          });
          return api.ask(question, workspaceId).pipe(
            tap((event) => {
              if (version !== auth.sessionVersion()) return;
              if (event.result)
                patchState(store, {
                  result: event.result,
                  partial: '',
                  loading: false,
                });
              else if (event.text)
                patchState(store, { partial: store.partial() + event.text });
            }),
            catchError((error) => {
              if (version === auth.sessionVersion())
                patchState(store, {
                  loading: false,
                  partial: '',
                  error: [401, 403, 404].includes(error.status)
                    ? 'denied'
                    : 'failed',
                });
              return EMPTY;
            }),
          );
        }),
      ),
    );
    function ensureSession() {
      const version = auth.sessionVersion();
      if (store.sessionVersion() === version) return;
      request(null);
      patchState(store, { ...initialState, sessionVersion: version });
    }
    return {
      ensureSession,
      ask(question: string) {
        ensureSession();
        request(question);
      },
    };
  }),
  withHooks({
    onInit(store) {
      effect(() => store.ensureSession());
    },
  }),
);
