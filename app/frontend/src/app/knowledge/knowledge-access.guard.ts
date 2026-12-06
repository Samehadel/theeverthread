import type { CapturePage } from './capture-page';
import { HttpErrorResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { CanActivateFn, CanDeactivateFn, Router } from '@angular/router';
import { catchError, map, of, switchMap } from 'rxjs';
import { IdentityApi } from '../identity/identity.api';
import { AuthStore } from '../core/auth.store';
import {
  rememberKnowledgeReturn,
  clearKnowledgeReturn,
  knowledgeReturn,
} from '../core/knowledge-return';

export const knowledgeAccess: CanActivateFn = (_route, state) => {
  const auth = inject(AuthStore);
  const router = inject(Router);
  // Revalidate membership before displaying any restored workspace content.
  const api = inject(IdentityApi);
  const workspaceId = auth.account()?.workspaceId;
  if (auth.account() && !workspaceId)
    return router.createUrlTree(['/workspace']);
  return (workspaceId ? api.selectWorkspace(workspaceId) : api.current()).pipe(
    map((account) => {
      auth.setAccount(account);
      const destination =
        state.url === '/knowledge' ? knowledgeReturn() : null;
      if (destination) return router.parseUrl(destination);
      return account.workspaceId ? true : router.createUrlTree(['/workspace']);
    }),
    catchError(() => {
      auth.clear();
      return of(router.createUrlTree(['/login']));
    }),
  );
};

export const ticketAccess: CanActivateFn = (route, state) => {
  const requested = route.queryParamMap.get('workspace');
  if (!requested) return knowledgeAccess(route, state);
  const router = inject(Router);
  if (!/^[1-9]\d*$/.test(requested)) return router.createUrlTree(['/knowledge']);
  const auth = inject(AuthStore);
  const api = inject(IdentityApi);
  return api.current().pipe(
    switchMap(() => api.selectWorkspace(requested)),
    map((account) => {
      auth.setAccount(account);
      return true;
    }),
    catchError((error: HttpErrorResponse) => {
      if (error.status !== 401) {
        clearKnowledgeReturn(state.url);
        return of(router.createUrlTree(['/workspace']));
      }
      auth.clear();
      rememberKnowledgeReturn(state.url);
      return of(router.createUrlTree(['/login']));
    }),
  );
};

export const chatReviewAccess: CanActivateFn = (_route, state) => {
  const router = inject(Router);
  const auth = inject(AuthStore);
  return inject(IdentityApi).current().pipe(
    map((account) => {
      auth.restoreAccount(account);
      return true;
    }),
    catchError((error: HttpErrorResponse) => {
      if (error.status !== 401) return of(true);
      auth.clear();
      rememberKnowledgeReturn(state.url);
      return of(router.createUrlTree(['/login']));
    }),
  );
};

export const unsavedCapture: CanDeactivateFn<CapturePage> = (page) =>
  page.canLeave();
