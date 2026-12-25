import {expect, test, type Page} from '@playwright/test';
import {env} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

const id = 'conversion-demo';
const dashboard = '/settings/transcoding';
const options = `${dashboard}/${id}`;
const savings = {videos: 0, original_bytes: 0, current_bytes: 0, saved_bytes: 0, percent: 0};

async function fixture(page: Page, {legacy = false, enabled = false} = {}) {
  const state = {
    name: 'Demo', policy: {enabled, codec: 'av1', quality: 'balanced', compute: 'auto'},
    token: 'a'.repeat(64), removed: false, paused: false, writes: 0, afterWrite: () => {},
  };
  const snapshot = () => ({policy: state.policy, policy_token: legacy ? undefined : state.token, pending: 0, savings});
  await page.route('**/api/transcoding', route => {
    if (state.paused) return route.fulfill({status: 503, json: {error: {code: 'unknown', message: 'Offline'}}});
    const libraries = state.removed ? [] : [{id, name: state.name, ...snapshot()}];
    return route.fulfill({json: {libraries, jobs: [], savings, generated_at: 1}});
  });
  await page.route(`**/api/libraries/${id}`, route => route.fulfill({json: {id, name: state.name}}));
  const endpoint = `/api/libraries/${id}/conversion`;
  await page.route(url => url.pathname === endpoint || url.pathname === `${endpoint}/retry`, route => {
    const request = route.request();
    if (state.removed) return route.fulfill({status: 404, json: {error: {code: 'not_found', message: 'Unavailable'}}});
    if (request.method() !== 'GET') {
      state.writes++;
      if (request.method() === 'PUT') {
        state.policy = request.postDataJSON();
        state.token = 'b'.repeat(64);
      }
      state.afterWrite();
    }
    return route.fulfill({json: {...snapshot(), library_name: legacy ? undefined : state.name, encoders: [], retryable: 1, jobs: []}});
  });
  return state;
}

async function review(page: Page, path: string) {
  await page.goto(path);
  await page.getByRole('switch', {name: path === dashboard ? 'Demo' : 'Convert automatically'}).press('Space');
  if (path === options) await page.getByRole('button', {name: 'Save changes'}).click();
  const dialog = page.getByRole('alertdialog', {name: 'Permanently replace originals?'});
  await expect(dialog).toBeVisible();
  return dialog;
}

for (const path of [dashboard, options]) {
  test(`${path} retires saved feedback on a later rename without a dismissal warning`, async ({page}) => {
    const state = await fixture(page);
    const dialog = await review(page, path);
    await dialog.getByRole('button', {name: 'Allow'}).click();
    await expect(dialog).toBeHidden();
    await expect(page.getByText(/^Saved\./)).toBeVisible();
    await expect(page.getByText(/Confirmation closed/)).toHaveCount(0);
    state.name = 'Renamed';
    await expect(page.getByRole(path === dashboard ? 'switch' : 'heading', {name: /Renamed/})).toBeVisible();
    await expect(page.getByText(/^Saved\./)).toHaveCount(0);
  });
}

test('dashboard rejects a successful response with different conversion settings', async ({page}) => {
  const state = await fixture(page);
  state.afterWrite = () => { state.policy.codec = 'hevc'; };
  const dialog = await review(page, dashboard);
  await dialog.getByRole('button', {name: 'Allow'}).click();
  await expect(page.getByText(/Could not confirm the change/)).toBeVisible();
  await expect(page.getByText(/On · H.265/)).toBeVisible();
  await expect(page.getByText(/^Saved\./)).toHaveCount(0);
});

test('legacy rename during save keeps the draft until explicitly discarded', async ({page}) => {
  const state = await fixture(page, {legacy: true});
  state.afterWrite = () => { state.name = 'Renamed'; };
  const dialog = await review(page, options);
  await dialog.getByRole('button', {name: 'Allow'}).click();
  await expect(page.getByText(/Discard your edits/)).toBeVisible();
  await expect(page.getByRole('switch', {name: 'Convert automatically'})).toBeChecked();
  await expect(page.getByRole('button', {name: 'Save changes'})).toBeDisabled();
  await page.getByRole('button', {name: 'Discard changes'}).click();
  await expect(page.getByText(/Discard your edits/)).toHaveCount(0);
});

test('retry with changed settings never promises another check', async ({page}) => {
  const state = await fixture(page, {enabled: true});
  state.afterWrite = () => { state.policy.enabled = false; };
  await page.goto(options);
  await page.getByRole('button', {name: 'Retry stopped conversions'}).click();
  await expect(page.getByText(/Could not confirm the change/)).toBeVisible();
  await expect(page.getByText(/will be checked again/)).toHaveCount(0);
});

test('legacy retry feedback stays cleared when a policy changes away and back', async ({page}) => {
  const state = await fixture(page, {legacy: true, enabled: true});
  await page.goto(options);
  const retry = page.getByRole('button', {name: 'Retry stopped conversions'});
  const success = page.getByText(/will be checked again/);
  await retry.click();
  await expect(success).toBeVisible();
  state.policy.enabled = false;
  await expect(page.getByRole('switch', {name: 'Convert automatically'})).not.toBeChecked();
  await expect(success).toHaveCount(0);
  state.policy.enabled = true;
  await expect(retry).toBeEnabled();
  await expect(success).toHaveCount(0);
});

test('manual cancellation closes quietly without writing', async ({page}) => {
  const state = await fixture(page);
  const dialog = await review(page, dashboard);
  await dialog.getByRole('button', {name: 'Cancel'}).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText(/Confirmation closed/)).toHaveCount(0);
  expect(state.writes).toBe(0);
});

test('losing access during review explains dismissal without retaining the library name', async ({page}) => {
  const state = await fixture(page);
  const dialog = await review(page, options);
  state.removed = true;
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('alert').filter({hasText: /Confirmation closed/})).toContainText(/no longer available.*Refresh/);
  await expect(page.getByText(/Demo/)).toHaveCount(0);
  expect(state.writes).toBe(0);
});

for (const reason of ['renamed', 'removed', 'paused', 'changed'] as const) {
  test(`confirmation explains recovery when the library is ${reason} during review`, async ({page}) => {
    const state = await fixture(page);
    const dialog = await review(page, reason === 'changed' ? options : dashboard);
    if (reason === 'renamed') state.name = 'Renamed';
    else if (reason === 'changed') state.token = 'c'.repeat(64);
    else state[reason] = true;
    await expect(dialog).toBeHidden();
    const recovery = {
      renamed: /renamed.*Check the new name/, removed: /no longer available.*Refresh/,
      paused: /paused.*Refresh/, changed: /settings changed.*Discard your edits/,
    };
    await expect(page.getByRole('alert').filter({hasText: /Confirmation closed/})).toContainText(recovery[reason]);
    expect(state.writes).toBe(0);
  });
}
