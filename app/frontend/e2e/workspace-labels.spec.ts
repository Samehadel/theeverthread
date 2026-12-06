import { expect, Page, test } from '@playwright/test';

const workspace = {
  id: 'author',
  fullName: 'Ada Lovelace',
  workspaceId: 'workspace',
  workspaceName: 'Operations',
  accessRole: 'MEMBER',
  workspaces: [{ id: 'workspace', name: 'Operations', role: 'MEMBER' }],
};

async function mockWorkspace(page: Page) {
  await page.route('**/api/auth/me', (route) =>
    route.fulfill({ json: { data: workspace } }),
  );
  await page.route('**/api/workspaces/**', (route) =>
    route.fulfill({ json: { data: workspace } }),
  );
}

test('replaces the loading state when an older backend returns label names', async ({ page }) => {
  await mockWorkspace(page);
  let respond!: () => void;
  const ready = new Promise<void>((resolve) => { respond = resolve; });
  await page.route('**/api/knowledge/tickets/labels', async (route) => {
    await ready;
    await route.fulfill({ json: { data: ['Incident response', 'Runbooks'] } });
  });

  await page.goto('/workspace/labels');
  const catalog = page.getByRole('region', { name: 'Saved labels' });
  await expect(catalog.getByText('Loading workspace labels…')).toBeAttached();
  respond();

  await expect(catalog.getByText('Runbooks', { exact: true })).toBeVisible();
  await expect(catalog.getByText('Loading workspace labels…')).toHaveCount(0);
  await catalog.getByRole('searchbox', { name: 'Search labels' }).fill('incident');
  await expect(catalog.getByText('Incident response', { exact: true })).toBeVisible();
  await expect(catalog.getByText('Runbooks', { exact: true })).toHaveCount(0);
});

test('shows an error and recovers when a successful response has invalid label data', async ({ page }) => {
  await mockWorkspace(page);
  let requests = 0;
  await page.route('**/api/knowledge/tickets/labels', async (route) => {
    requests++;
    await route.fulfill({
      json: { data: requests === 1 ? [{ color: 'teal' }] : [{ name: 'Runbooks', color: 'blue' }] },
    });
  });

  await page.goto('/workspace/labels');
  const catalog = page.getByRole('region', { name: 'Saved labels' });
  await expect(catalog.getByRole('alert')).toContainText('Workspace labels could not be loaded.');
  await catalog.getByRole('button', { name: 'Retry loading labels' }).click();
  await expect(catalog.getByText('Runbooks', { exact: true })).toHaveAttribute('data-label-color', 'blue');
  await expect(catalog.getByRole('alert')).toHaveCount(0);
});
