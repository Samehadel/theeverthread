import { test, expect, APIRequestContext } from '@playwright/test';

const mailbox = process.env['RESEND_STUB_URL'] ?? 'http://127.0.0.1:8025';
async function verification(request: APIRequestContext, email: string) {
  let link = '';
  await expect
    .poll(
      async () => {
        const response = await request.get(
          `${mailbox}/test/mailbox?recipient=${encodeURIComponent(email)}`,
        );
        const { text } = await response.json();
        link = /http[^\s]+\/verify#[^\s]+/.exec(text ?? '')?.[0] ?? '';
        return !!link;
      },
      { timeout: 20000 },
    )
    .toBe(true);
  const url = new URL(link);
  return url.pathname + url.hash;
}

for (const viewport of [
  { width: 1440, height: 1000 },
  { width: 390, height: 844 },
]) {
  test.describe(`Personal signup at ${viewport.width}px`, () => {
    test.use({ viewport });
    test('verifies email and opens an isolated personal knowledge workspace', async ({
      page,
      request,
    }) => {
      const email = `personal-${viewport.width}-${Date.now()}@example.com`;
      await page.goto('/');
      await page
        .getByRole('link', { name: 'Create account', exact: true })
        .first()
        .click();
      await expect(page).toHaveURL(/\/signup$/);
      await expect(
        page.getByLabel('Company name', { exact: true }),
      ).toHaveCount(0);
      await expect(
        page.getByLabel('Professional role', { exact: true }),
      ).toHaveCount(0);
      await expect(
        page.getByText('One account. Multiple workspaces.', { exact: false }),
      ).toBeVisible();
      await page
        .getByLabel('Full name', { exact: true })
        .fill('Personal Browser');
      await page.getByLabel('Email address', { exact: true }).fill(email);
      await page.getByLabel('Password', { exact: true }).fill('Validpass!');
      await page
        .getByLabel('Confirm password', { exact: true })
        .fill('Validpass!');
      await page
        .getByRole('button', { name: 'Create account', exact: true })
        .click();
      await expect(
        page.getByRole('heading', { name: 'Verification email status' }),
      ).toBeVisible();
      await page.goto(await verification(request, email));
      await expect(page).toHaveURL(/\/knowledge$/);
      await expect(
        page.getByRole('heading', { name: 'Knowledge', exact: true }),
      ).toBeVisible();
      await expect(
        page.getByRole('heading', { name: 'Knowledge', exact: true }),
      ).toBeVisible();
      const navigation = page.getByRole('button', { name: 'Open navigation' });
      if (await navigation.isVisible()) await navigation.click();
      await expect(
        page.getByRole('link', { name: 'Team', exact: true }),
      ).toBeVisible();
      const close = page
        .getByRole('button', { name: 'Close navigation', exact: true })
        .first();
      if (await close.isVisible()) await close.click();
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth,
        ),
      ).toBe(true);
      const me = await (await page.request.get('/api/auth/me')).json();
      expect(me.data.workspaceId).toBeTruthy();
      expect(me.data.workspaces).toHaveLength(1);
      expect(me.data.accessRole).toBe('OWNER');
      if (await navigation.isVisible()) await navigation.click();
      const labelsLink = page.getByRole('link', { name: 'Labels', exact: true });
      expect(await labelsLink.evaluate((link) => link.previousElementSibling?.getAttribute('href')))
        .toBe('/workspace/settings');
      await labelsLink.click();
      await expect(page).toHaveURL(/\/workspace\/labels$/);
      await expect(page.locator('a[href="/workspace/labels"]')).toHaveAttribute('aria-current', 'page');
      const catalog = page.getByRole('region', { name: 'Saved labels' });
      await expect(catalog.getByText('No reusable labels yet.')).toBeVisible();

      const createLabel = page.getByRole('region', { name: 'New label' });
      const labelName = createLabel.getByRole('textbox', { name: 'Workspace label name' });
      const jump = page.getByRole('button', { name: 'New label', exact: true });
      if (await jump.isVisible()) {
        await jump.click();
        await expect(labelName).toBeFocused();
      }
      await labelName.fill('Runbooks');
      await createLabel.getByRole('radio', { name: 'Blue' }).check();
      await expect(createLabel.getByText('Runbooks', { exact: true })).toHaveAttribute('data-label-color', 'blue');
      await createLabel.getByRole('button', { name: 'Add workspace label' }).click();
      await expect(catalog.getByText('Runbooks', { exact: true })).toHaveCSS('color', 'rgb(132, 182, 255)');
      await labelName.fill('runbooks');
      await expect(createLabel.getByText('A workspace label with this name already exists.')).toBeVisible();
      await expect(createLabel.getByRole('button', { name: 'Add workspace label' })).toBeDisabled();
      await catalog.getByRole('searchbox', { name: 'Search labels' }).fill('Archived');
      await expect(catalog.getByText('No labels match your search.')).toBeVisible();
      await catalog.getByRole('button', { name: 'Clear search' }).click();
      await expect(catalog.getByText('Runbooks', { exact: true })).toBeVisible();

      await labelName.fill('Incident response');
      await createLabel.getByRole('radio', { name: 'Teal' }).check();
      await createLabel.getByRole('button', { name: 'Add workspace label' }).click();
      await expect(catalog.getByText('Incident response', { exact: true })).toBeVisible();

      await page.goto('/knowledge/new');
      await expect(page.getByRole('link', { name: 'Manage workspace labels' }))
        .toHaveAttribute('href', '/workspace/labels');
      const labelPicker = page.getByRole('combobox', { name: 'Manual labels' });
      await labelPicker.click();
      await page.getByRole('option', { name: 'Runbooks', exact: true }).click();
      await expect(labelPicker).toHaveAttribute('aria-expanded', 'true');
      await page.getByRole('option', { name: 'Incident response', exact: true }).click();
      await expect(page.getByRole('button', { name: 'Remove label Runbooks' })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Remove label Incident response' })).toBeVisible();
      await expect(
        page.getByRole('heading', {
          name: 'Workspace visibility',
          exact: true,
        }),
      ).toBeVisible();
      await page
        .getByLabel('Title Required', { exact: true })
        .fill('My private lesson');
      await page
        .getByLabel('Writing template', { exact: true })
        .selectOption('Coding');
      const editor = page.getByRole('textbox', { name: 'Details Required' });
      await editor.fill('Code captured in my personal workspace.');
      await editor.press('End');
      await editor.press('Enter');
      await page.getByRole('button', { name: '</> Code', exact: true }).click();
      await page.keyboard.type('return personal;');
      await expect(editor.locator('pre')).toContainText('return personal;');
      await labelPicker.fill('Kestrel workflow');
      await page
        .getByRole('button', { name: 'Publish ticket', exact: true })
        .click();
      await expect(page).toHaveURL(/\/knowledge\/tickets\//);
      await expect(
        page.getByRole('heading', { name: 'My private lesson' }),
      ).toBeVisible();
      const savedLabels = page.getByRole('region', { name: 'Manual labels' });
      await expect(savedLabels.getByRole('listitem')).toHaveCount(3);
      await expect(page.locator('app-details-view + .knowledge-ticket-labels + .knowledge-classification')).toBeVisible();
      await expect(savedLabels).toHaveCSS('border-top-style', 'solid');
      await expect(savedLabels.getByText('Kestrel workflow', { exact: true })).toBeVisible();
      await expect(savedLabels.getByText('Runbooks', { exact: true })).toHaveAttribute('data-label-color', 'blue');
      await expect(savedLabels.getByText('Incident response', { exact: true })).toHaveAttribute('data-label-color', 'teal');
      await page.goto('/knowledge/new');
      await labelPicker.click();
      await expect(page.getByRole('option', { name: 'Runbooks' })).toBeVisible();
      await expect(page.getByRole('option', { name: 'Kestrel workflow' })).toHaveCount(0);
      await page.goto('/knowledge');
      const search = page.getByRole('searchbox', { name: 'Search workspace knowledge' });
      await search.fill('Kestrel workflow');
      await search.press('Enter');
      await page.getByRole('combobox', { name: 'Manual labels' }).selectOption('Kestrel workflow');
      const ticket = page.getByRole('link', { name: /My private lesson/ });
      const card = page.locator('.knowledge-list-row').filter({ has: ticket });
      const cardLabels = card.getByRole('list', { name: 'Manual labels' });
      await expect(card.locator('.knowledge-ticket-meta + .knowledge-manual-labels + .knowledge-summary-attributes')).toBeVisible();
      await expect(cardLabels).toHaveCSS('border-top-style', 'solid');
      await expect(cardLabels.getByRole('listitem')).toHaveText([
        'Incident response', 'Kestrel workflow', 'Runbooks',
      ]);
      await expect(cardLabels.getByText('Runbooks', { exact: true })).toHaveCSS('color', 'rgb(132, 182, 255)');
      await ticket.click();
      await page.getByRole('link', { name: 'Edit ticket' }).click();
      await page.getByRole('button', { name: 'Remove label Kestrel workflow' }).click();
      await page.getByRole('button', { name: 'Remove label Incident response' }).click();
      await page.getByRole('button', { name: 'Save changes' }).click();
      await expect(page.getByText('Your ticket has been updated.')).toBeVisible();
      await expect(savedLabels.getByRole('listitem')).toHaveText(['Runbooks']);
      await page.getByRole('link', { name: 'Back to knowledge' }).click();
      await expect(page.getByRole('heading', { name: 'No tickets match your search' })).toBeVisible();
      await page.goto('/knowledge');
      await expect(cardLabels.getByRole('listitem')).toHaveText(['Runbooks']);

      await page.goto('/workspace/labels');
      const edit = catalog.getByRole('button', { name: 'Edit Runbooks' });
      const removeRunbooks = catalog.getByRole('button', { name: 'Remove Runbooks' });
      await expect(catalog.getByText('Blue', { exact: true })).toHaveCount(0);
      await expect(edit.locator('svg')).toBeVisible();
      await expect(removeRunbooks.locator('svg')).toBeVisible();
      await expect(edit).toHaveCSS('background-color', 'rgb(58, 50, 78)');
      await expect(removeRunbooks).toHaveCSS('background-color', 'rgb(72, 45, 56)');
      await edit.click();
      const editLabel = page.getByRole('region', { name: 'Edit label' });
      await expect(editLabel.getByRole('textbox', { name: 'Workspace label name' })).toHaveValue('Runbooks');
      await editLabel.getByRole('textbox', { name: 'Workspace label name' }).fill('Operator runbooks');
      await editLabel.getByRole('radio', { name: 'Amber' }).check();
      await editLabel.getByRole('button', { name: 'Save changes' }).click();
      await expect(catalog.getByText('Operator runbooks', { exact: true })).toHaveAttribute('data-label-color', 'amber');

      await page.goto('/knowledge');
      await expect(cardLabels.getByRole('listitem')).toHaveText(['Operator runbooks']);
      await expect(cardLabels.getByText('Operator runbooks', { exact: true })).toHaveCSS('color', 'rgb(244, 190, 115)');

      await page.goto('/workspace/labels');
      const remove = catalog.getByRole('button', { name: 'Remove Operator runbooks' });
      await remove.click();
      const confirmation = page.getByRole('dialog', { name: 'Delete workspace label?' });
      await expect(confirmation.getByRole('button', { name: 'Cancel' })).toBeFocused();
      await confirmation.getByRole('button', { name: 'Cancel' }).click();
      await expect(remove).toBeVisible();
      await remove.click();
      await confirmation.getByRole('button', { name: 'Delete', exact: true }).click();
      await expect(confirmation).toHaveCount(0);
      await expect(catalog.getByText('Operator runbooks', { exact: true })).toHaveCount(0);

      await page.goto('/knowledge');
      await expect(cardLabels.getByRole('listitem')).toHaveText(['Operator runbooks']);
      await expect(cardLabels.locator('[data-label-color]')).toHaveCount(0);
      await ticket.click();
      await expect(savedLabels.getByRole('listitem')).toHaveText(['Operator runbooks']);

      await page.getByRole('link', { name: 'Edit ticket' }).click();
      await page.getByRole('button', { name: 'Remove label Operator runbooks' }).click();
      await page.getByRole('button', { name: 'Save changes' }).click();
      await expect(page.getByText('Your ticket has been updated.')).toBeVisible();
      await expect(savedLabels).toHaveCount(0);
      await page.getByRole('link', { name: 'Back to knowledge' }).click();
      await expect(ticket).toBeVisible();
      await expect(cardLabels).toHaveCount(0);
    });
  });
}

test('provider denial has actionable feedback and linking requires explicit confirmation', async ({
  page,
}) => {
  let confirmed = false;
  await page.route('**/api/auth/social/providers', (route) =>
    route.fulfill({
      json: {
        data: [
          { id: 'linkedin', available: true },
          { id: 'facebook', available: true },
        ],
      },
    }),
  );
  await page.goto('/login?social=PROVIDER_AUTHENTICATION_FAILED');
  await expect(
    page.getByText('Provider sign-in was cancelled', { exact: false }),
  ).toBeVisible();
  await expect(
    page.getByRole('link', { name: 'Continue with LinkedIn' }),
  ).toHaveCount(0);
  await page.route('**/api/auth/social/pending', (route) =>
    route.fulfill({ json: { data: { provider: 'linkedin' } } }),
  );
  await page.route('**/api/auth/csrf', (route) =>
    route.fulfill({
      json: { data: { token: 'test', headerName: 'X-CSRF-TOKEN' } },
    }),
  );
  await page.route('**/api/auth/social/link', (route) => {
    confirmed = true;
    expect(route.request().postDataJSON()).toEqual({});
    return route.fulfill({
      json: {
        data: {
          id: 'personal',
          email: 'person@example.com',
          fullName: 'Person',
          workspaceId: null,
          workspaceName: null,
          professionalRole: 'OTHER',
          accessRole: 'INDIVIDUAL',
        },
      },
    });
  });
  await page.goto('/link-account');
  await expect(
    page.getByRole('button', { name: 'Confirm provider link' }),
  ).toBeVisible();
  expect(confirmed).toBe(false);
  await page.getByRole('button', { name: 'Confirm provider link' }).click();
  await expect(
    page.getByRole('heading', { name: 'Your accounts are connected' }),
  ).toBeVisible();
  expect(confirmed).toBe(true);
});

test('shows queued and confirmed invitation delivery on both owner screens', async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const email = `invite-owner-${Date.now()}@example.com`;
  const recipient = `invite-recipient-${Date.now()}@example.com`;
  await page.goto('/signup');
  await page.getByLabel('Full name', { exact: true }).fill('Invitation Owner');
  await page.getByLabel('Email address', { exact: true }).fill(email);
  await page.getByLabel('Password', { exact: true }).fill('Validpass!');
  await page.getByLabel('Confirm password', { exact: true }).fill('Validpass!');
  await page
    .getByRole('button', { name: 'Create account', exact: true })
    .click();
  await page.goto(await verification(request, email));
  await expect(page).toHaveURL(/\/knowledge$/);

  await page.goto('/workspace/invitations');
  await page.getByLabel('Email address 1', { exact: true }).fill(recipient);
  await page
    .getByRole('button', { name: 'Send invitation', exact: true })
    .click();
  await expect(page.getByText('Email queued.', { exact: false })).toBeVisible();
  await expect(
    page.getByRole('button', { name: 'Add another invitation' }),
  ).toBeVisible();
  const check = page.getByRole('button', { name: 'Check send status' });
  await expect(async () => {
    if (await check.isVisible()) await check.click();
    await expect(
      page.getByText('The recipient’s mail server accepted the invitation.'),
    ).toBeVisible({ timeout: 1000 });
  }).toPass({ timeout: 15000 });

  await page.getByRole('link', { name: 'Manage your team' }).click();
  await expect(
    page.getByRole('row').filter({ hasText: recipient }),
  ).toContainText('Delivered to mail server');
});
