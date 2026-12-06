import { BACKGROUND_REQUEST } from '../core/loading.interceptor';
import { inject, Injectable } from '@angular/core';
import { AuthStore } from '../core/auth.store';
import { WorkspaceContext } from '../core/workspace-context';
import {
  HttpClient,
  HttpEventType,
  HttpContext,
  HttpErrorResponse,
} from '@angular/common/http';
import { map, mergeMap, switchMap, throwError } from 'rxjs';
import {
  AskResult,
  Ticket,
  TicketPageResult,
  WorkspaceLabel,
  WorkspaceLabelColor,
  workspaceLabelColors,
  TicketContent,
  Refinement,
  RefinementField,
  RefinementMode,
} from './knowledge.models';

/** Servers from before label colors returned plain names. Normalize both forms before rendering. */
function decodeManualLabels(value: unknown): WorkspaceLabel[] {
  if (!Array.isArray(value)) throw new Error('Invalid workspace label response');

  return value.map((entry: unknown) => {
    if (typeof entry === 'string' && entry.trim()) {
      return { name: entry, color: null };
    }
    if (!entry || typeof entry !== 'object' || !('name' in entry) ||
        typeof entry.name !== 'string' || !entry.name.trim()) {
      throw new Error('Invalid workspace label');
    }
    const color = 'color' in entry
      ? workspaceLabelColors.find((choice) => choice === entry.color) ?? null
      : null;
    return { name: entry.name, color };
  });
}

@Injectable({ providedIn: 'root' })
export class KnowledgeApi {
  private readonly http = inject(HttpClient);
  private readonly context = inject(WorkspaceContext);
  private readonly auth = inject(AuthStore);
  attributes() {
    return this.http
      .get<{
        data: Record<string, string>;
      }>('/api/knowledge/tickets/attributes')
      .pipe(map((response) => response.data));
  }
  manualLabels(assigned = false) {
    return this.http
      .get<{ data: unknown }>('/api/knowledge/tickets/labels', {
        params: assigned ? { assigned: true } : {},
      })
      .pipe(map((response) => decodeManualLabels(response?.data)));
  }
  createWorkspaceLabel(name: string, color: WorkspaceLabelColor, workspaceId: string) {
    return this.post<WorkspaceLabel>('/api/knowledge/tickets/labels', { name, color }, workspaceId);
  }
  updateWorkspaceLabel(previous: string, name: string, color: WorkspaceLabelColor, workspaceId: string) {
    return this.post<WorkspaceLabel>(
      '/api/knowledge/tickets/labels?name=' + encodeURIComponent(previous),
      { name, color },
      workspaceId,
      'PUT',
    );
  }
  deleteWorkspaceLabel(name: string, workspaceId: string) {
    return this.post<WorkspaceLabel>(
      '/api/knowledge/tickets/labels?name=' + encodeURIComponent(name),
      null,
      workspaceId,
      'DELETE',
    );
  }
  browse(detailsType: string, cursor: string | null, query = '', label = '') {
    const params: Record<string, string> = {};
    if (detailsType) params['detailsType'] = detailsType;
    if (cursor) params['cursor'] = cursor;
    if (query) params['q'] = query;
    if (label) params['label'] = label;
    return this.http
      .get<{ data: TicketPageResult }>('/api/knowledge/tickets', { params })
      .pipe(map((response) => response.data));
  }
  ask(question: string, workspaceId: string) {
    const accountId = this.auth.account()?.id;
    return this.http
      .get<{ data: { token: string; headerName: string } }>('/api/auth/csrf')
      .pipe(
        switchMap(({ data }) => {
          if (
            this.context.id() !== workspaceId ||
            this.auth.account()?.id !== accountId
          )
            return throwError(() => new HttpErrorResponse({ status: 403 }));
          let offset = 0;
          let completed = false;
          return this.http
            .post(
              '/api/knowledge/tickets/ask',
              { question },
              {
                headers: {
                  [data.headerName]: data.token,
                  'X-Workspace-Id': workspaceId,
                  'X-Ask-Stream': '1',
                  Accept: 'application/x-ndjson',
                },
                observe: 'events',
                responseType: 'text',
                reportProgress: true,
              },
            )
            .pipe(
              mergeMap((event) => {
                const final = event.type === HttpEventType.Response;
                const body = final
                  ? (event.body ?? '')
                  : event.type === HttpEventType.DownloadProgress
                    ? (event.partialText ?? '')
                    : '';
                if (
                  final &&
                  offset === 0 &&
                  event.headers
                    .get('Content-Type')
                    ?.includes('application/json')
                ) {
                  const result =
                    typeof body === 'string' ? JSON.parse(body) : body;
                  return [{ result: result.data as AskResult }];
                }
                if (final && typeof body !== 'string')
                  return [{ result: (body as { data: AskResult }).data }];
                const events: {
                  text?: string;
                  result?: AskResult;
                  error?: string;
                }[] = [];
                for (
                  let newline = body.indexOf('\n', offset);
                  newline !== -1;
                  newline = body.indexOf('\n', offset)
                ) {
                  const record = JSON.parse(body.slice(offset, newline));
                  offset = newline + 1;
                  if (record.error) throw new HttpErrorResponse({ status: record.status ?? 503 });
                  if (record.result) completed = true;
                  events.push(record);
                }
                if (final && !completed)
                  throw new Error('Incomplete answer stream');
                return events;
              }),
            );
        }),
      );
  }
  get(id: string, background = false) {
    return this.http
      .get<{ data: Ticket }>(`/api/knowledge/tickets/${id}`, {
        context: new HttpContext().set(BACKGROUND_REQUEST, background),
      })
      .pipe(map((r) => r.data));
  }
  create(submissionId: string, content: TicketContent, workspaceId: string, manualLabels?: string[]) {
    return this.post<Ticket>(
      '/api/knowledge/tickets',
      { submissionId, content, manualLabels },
      workspaceId,
    );
  }
  update(
    id: string,
    version: number,
    content: TicketContent,
    workspaceId: string,
    manualLabels?: string[],
  ) {
    return this.post<Ticket>(
      `/api/knowledge/tickets/${id}`,
      { version, content, manualLabels },
      workspaceId,
      'PUT',
    );
  }
  refine(
    content: TicketContent,
    field: RefinementField,
    workspaceId: string,
    mode: RefinementMode,
  ) {
    return this.post<Refinement>(
      '/api/knowledge/tickets/refine',
      { content, field, mode },
      workspaceId,
    );
  }
  private post<T>(
    url: string,
    body: unknown,
    workspaceId: string,
    method = 'POST',
  ) {
    const accountId = this.auth.account()?.id;
    return this.http
      .get<{ data: { token: string; headerName: string } }>('/api/auth/csrf')
      .pipe(
        switchMap((csrf) => {
          if (
            !workspaceId ||
            this.context.id() !== workspaceId ||
            this.auth.account()?.id !== accountId
          ) {
            return throwError(
              () =>
                new HttpErrorResponse({
                  status: 409,
                  error: {
                    error: {
                      code: 'WORKSPACE_SELECTION_REQUIRED',
                      message:
                        'This draft belongs to a different workspace. Return to its workspace or start a new capture.',
                    },
                  },
                }),
            );
          }
          return this.http.request<{ data: T }>(method, url, {
            body,
            headers: {
              [csrf.data.headerName]: csrf.data.token,
              'X-Workspace-Id': workspaceId,
            },
          });
        }),
        map((r) => r.data),
      );
  }
}
