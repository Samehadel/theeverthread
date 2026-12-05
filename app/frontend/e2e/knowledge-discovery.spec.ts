import { expect, test } from '@playwright/test';

const account = {
  id: '7',
  workspaceId: '11',
  fullName: 'Ada Lovelace',
  workspaceName: 'Engineering',
  accessRole: 'MEMBER',
};
const ticket = {
  id: '22',
  title: 'Free a busy development port',
  capturePreview: 'Local development notes.',
  matchPreview: 'Identify the process that is keeping the port open.',
  detailsType: 'Knowledge',
  authorName: 'Ada Lovelace',
  createdAt: '2026-11-28T09:00:00Z',
  classificationStatus: 'COMPLETE',
  attributes: ['area:backend'],
  manualLabels: ['Local tooling'],
};

for (const width of [1440, 390]) {
  test(`switches between ranked tickets and cited answers at ${width}px`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height: 844 });
    const sentQuestions: { workspace: string | undefined; question: string }[] =
      [];
    let askCalls = 0;
    await page.route('**/api/**', async (route) => {
      const request = route.request();
      const url = new URL(request.url());
      if (
        url.pathname === '/api/auth/me' ||
        url.pathname.startsWith('/api/workspaces/')
      ) {
        return route.fulfill({ json: { data: account } });
      }
      if (url.pathname === '/api/auth/csrf') {
        return route.fulfill({
          json: { data: { token: 'csrf', headerName: 'X-CSRF-TOKEN' } },
        });
      }
      if (url.pathname === '/api/knowledge/tickets/attributes') {
        return route.fulfill({ json: { data: { 'area:backend': 'Backend' } } });
      }
      if (url.pathname === '/api/knowledge/tickets/labels') {
        return route.fulfill({ json: { data: [{ name: 'Local tooling', color: 'teal' }] } });
      }
      if (url.pathname === '/api/knowledge/tickets') {
        const query = url.searchParams.get('q');
        return route.fulfill({
          json: {
            data: {
              items: query && query !== 'kill port' ? [] : [ticket],
              nextCursor: null,
            },
          },
        });
      }
      if (url.pathname === '/api/knowledge/tickets/ask') {
        askCalls++;
        sentQuestions.push({
          workspace: request.headers()['x-workspace-id'],
          question: request.postDataJSON().question,
        });
        if (askCalls === 1) return route.fulfill({ status: 503, json: {} });
        const found =
          sentQuestions.at(-1)?.question === 'How did we free the port?';
        const answer = found
          ? [
              width === 390 ? '```' : '```markdown',
              'Stop the **process** using the *port* `3000`.',
              '> Identify the listening process first.',
              '```java',
              'String message = "done";',
              '```',
              'Then try again.',
              '```',
            ].join('\n')
          : null;
        return route.fulfill({
          contentType: 'application/x-ndjson',
          body:
            [
              ...(answer ? [{ text: answer }] : []),
              {
                result: {
                  answer,
                  sources: found
                    ? [{ id: ticket.id, title: ticket.title }]
                    : [],
                },
              },
            ]
              .map((line) => JSON.stringify(line))
              .join('\n') + '\n',
        });
      }
      if (url.pathname === '/api/knowledge/tickets/22') {
        return route.fulfill({
          json: {
            data: {
              ...ticket,
              authorId: '7',
              version: 0,
              content: {
                title: ticket.title,
                capture: ticket.capturePreview,
                template: 'Knowledge',
                details: [{ type: 'paragraph', text: ticket.matchPreview }],
              },
            },
          },
        });
      }
      return route.fulfill({ status: 404 });
    });

    await page.goto('/knowledge');
    const search = page.getByRole('searchbox', {
      name: 'Search workspace knowledge',
    });
    await search.fill('unmatched phrase');
    await search.press('Enter');
    await expect(
      page.getByRole('heading', { name: 'No tickets match your search' }),
    ).toBeVisible();
    await search.fill('kill port');
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(page.getByRole('link', { name: ticket.title })).toBeVisible();
    await expect(page.getByText(ticket.matchPreview)).toBeVisible();
    await expect(page.getByText('Backend', { exact: true })).toBeVisible();
    const filtered = page.waitForRequest((request) => {
      const url = new URL(request.url());
      return url.pathname === '/api/knowledge/tickets' &&
        url.searchParams.get('q') === 'kill port' &&
        url.searchParams.get('label') === 'Local tooling';
    });
    await page.getByRole('combobox', { name: 'Manual labels' }).selectOption('Local tooling');
    await filtered;
    await expect(page.locator('.knowledge-list').getByText('Local tooling', { exact: true })).toBeVisible();

    await page.getByRole('radio', { name: 'Ask', exact: true }).check();
    const question = page.getByRole('textbox', {
      name: 'Ask about workspace knowledge',
    });
    await question.fill('How did we free the port?');
    await page.getByRole('button', { name: 'Ask a question' }).click();
    await expect(page.getByRole('alert')).toContainText(
      'could not be answered',
    );
    await page.getByRole('button', { name: 'Try again' }).click();
    await expect(
      page.getByRole('heading', { name: 'Workspace answer' }),
    ).toBeVisible();
    await expect(page.locator('.knowledge-answer blockquote')).toHaveText(
      'Identify the listening process first.',
    );
    await expect(page.locator('.knowledge-answer .hljs-string')).toHaveText(
      '"done"',
    );
    const rendered = page.locator('.knowledge-answer app-answer-markup');
    await expect(rendered.locator('figure')).toHaveCount(1);
    await expect(rendered.locator('p strong')).toHaveText('process');
    await expect(rendered.locator('p em')).toHaveText('port');
    await expect(rendered.locator('p code')).toHaveText('3000');
    await expect(rendered.getByText('Then try again.')).toBeVisible();
    expect(sentQuestions).toEqual(
      Array.from({ length: 2 }, () => ({
        workspace: '11',
        question: 'How did we free the port?',
      })),
    );
    await page.getByRole('link', { name: ticket.title }).click();
    await expect(page).toHaveURL(/\/knowledge\/tickets\/22$/);
    await expect(page.getByText('Local tooling', { exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Back to knowledge' }).click();
    await expect(
      page.getByRole('radio', { name: 'Ask', exact: true }),
    ).toBeChecked();
    await expect(
      page.getByRole('heading', { name: 'Workspace answer' }),
    ).toBeVisible();

    await question.fill('How did we grow tomatoes?');
    await page.getByRole('button', { name: 'Ask a question' }).click();
    await expect(
      page.getByRole('heading', { name: /enough workspace knowledge/ }),
    ).toBeVisible();
    await page.getByRole('radio', { name: 'Search', exact: true }).check();
    await expect(search).toHaveValue('kill port');
    await page.getByRole('button', { name: 'Clear search' }).click();
    await expect(search).toHaveValue('');
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
    ).toBe(true);
  });
}
