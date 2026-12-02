import { HttpEventType, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AuthStore } from '../core/auth.store';
import { Account } from '../identity/identity.api';
import { AskStore } from './ask.store';

const account = { id: '7', workspaceId: '11' } as Account;

describe('Workspace answers', () => {
  let auth: InstanceType<typeof AuthStore>;
  let store: InstanceType<typeof AskStore>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    auth = TestBed.inject(AuthStore);
    auth.setAccount(account);
    store = TestBed.inject(AskStore);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function ask(question: string) {
    store.ask(question);
    http
      .expectOne('/api/auth/csrf')
      .flush({ data: { headerName: 'X-CSRF-TOKEN', token: 'test' } });
    return http.expectOne({
      method: 'POST',
      url: '/api/knowledge/tickets/ask',
    });
  }

  it('cancels a superseded workspace request and clears the question and sources', () => {
    const pending = ask('What did we decide?');
    expect(pending.request.headers.get('X-Workspace-Id')).toBe('11');
    expect(pending.request.body).toEqual({ question: 'What did we decide?' });
    auth.setAccount({ ...account, workspaceId: '12' });
    TestBed.tick();
    expect(pending.cancelled).toBe(true);
    expect(store.question()).toBe('');
    expect(store.loading()).toBe(false);
    expect(store.result()).toBeNull();

    const next = ask('How did we release?');
    expect(next.request.headers.get('X-Workspace-Id')).toBe('12');
    const partial = JSON.stringify({ text: 'Release ' }) + '\n';
    next.event({
      type: HttpEventType.DownloadProgress,
      loaded: partial.length,
      partialText: partial,
    });
    expect(store.partial()).toBe('Release ');
    expect(store.loading()).toBe(true);
    next.flush(
      partial +
        JSON.stringify({
          result: {
            answer: 'Release from main.',
            sources: [{ id: '9', title: 'Release notes' }],
          },
        }) +
        '\n',
    );
    expect(store.result()?.sources).toEqual([
      { id: '9', title: 'Release notes' },
    ]);
  });

  it('distinguishes failures, access denial, and insufficient workspace evidence', () => {
    const question = 'How did we release?';
    ask(question).flush({}, { status: 503, statusText: 'Unavailable' });
    expect(store.error()).toBe('failed');
    expect(store.question()).toBe(question);

    ask(question).flush(
      JSON.stringify({ result: { answer: null, sources: [] } }) + '\n',
    );
    expect(store.error()).toBeNull();
    expect(store.result()).toEqual({ answer: null, sources: [] });

    ask(question).flush({}, { status: 403, statusText: 'Forbidden' });
    expect(store.error()).toBe('denied');
    expect(store.result()).toBeNull();
  });
});
