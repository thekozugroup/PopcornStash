/** Real-file cleanup, filtered bulk import, and the browser's privacy gate. */
import fs from 'node:fs';
import {execFileSync} from 'node:child_process';
import path from 'node:path';
import {expect, test, type Page} from '@playwright/test';
import {env} from '../helpers/env';
import {pacePasskeyFlow, VirtualAuthenticator} from '../helpers/passkeys';

test.use({storageState: async ({}, use) => use(env.ownerState)});
test.describe.configure({mode: 'serial'});

test('cleanup removes only selected companions and whole-folder removal is opt in', async ({page}) => {
  const directory = path.join(env.stash, 'Cleanup fixture');
  fs.mkdirSync(directory);
  fs.writeFileSync(path.join(directory, 'video.mkv'), 'synthetic test video');
  fs.writeFileSync(path.join(directory, 'captions.srt'), '1\n00:00:00,000 --> 00:00:01,000\nExample');
  fs.writeFileSync(path.join(directory, 'instructions.txt'), 'Synthetic test instructions');
  await page.goto('/clean?folder=Cleanup%20fixture');
  await expect(page.getByRole('heading', {name: 'Clean files', exact: true})).toBeVisible();
  await page.getByRole('button', {name: 'Keep videos only', exact: true}).click();
  await expect(page.getByRole('checkbox', {name: 'video.mkv', exact: true})).not.toBeChecked();
  await expect(page.getByRole('checkbox', {name: 'captions.srt', exact: true})).toBeChecked();
  await page.screenshot({path: path.join(env.work, 'cleanup-desktop.png'), fullPage: true});
  await page.setViewportSize({width: 390, height: 844});
  await page.screenshot({path: path.join(env.work, 'cleanup-phone.png'), fullPage: true});
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', {name: 'Move selected to Trash', exact: true}).click();
  await page.getByRole('alertdialog').getByRole('button', {name: 'Move to Trash', exact: true}).click();
  await expect.poll(() => fs.readdirSync(directory)).toEqual(['video.mkv']);
  const trash = await (await page.request.get('/api/files/trash')).json() as {id: string; original_rel_path: string}[];
  const subtitle = trash.find(entry => entry.original_rel_path.endsWith('captions.srt'))!;
  expect((await page.request.post(`/api/files/trash/${subtitle.id}/restore`, {data: {}, headers: {Origin: env.publicUrl}})).status()).toBe(204);
  expect(fs.existsSync(path.join(directory, 'captions.srt'))).toBe(true);
  const created = await page.request.post('/api/libraries', {headers: {Origin: env.publicUrl}, data: {
    name: 'Cleanup fixture', icon: 'film', content_type: 'video', structure: 'one_offs', claims: [],
    folder: {mode: 'existing', name: 'Cleanup fixture'}, visibility: 'selected', member_ids: [],
  }});
  expect(created.status(), await created.text()).toBe(201);
  const library = await created.json() as {id: string};
  await page.goto(`/settings/libraries/${library.id}`);
  await page.getByRole('button', {name: 'Delete library', exact: true}).click();
  const dialog = page.getByRole('dialog', {name: 'Delete Cleanup fixture?', exact: true});
  const removeFolder = dialog.getByRole('checkbox', {name: 'Also remove the folder and all its files', exact: true});
  await expect(removeFolder).not.toBeChecked();
  await removeFolder.check();
  await expect(dialog.getByRole('button', {name: 'Delete library and folder'})).toBeDisabled();
  await dialog.getByLabel('Type Cleanup fixture to confirm').fill('Cleanup fixture');
  await dialog.getByRole('button', {name: 'Delete library and folder'}).click();
  await expect.poll(() => fs.existsSync(directory)).toBe(false);
});

test('Inbox imports a selected file type without importing other matching uploads', async ({page}) => {
  await page.goto('/');
  await page.request.put('/api/settings', {headers: {Origin: env.publicUrl}, data: {auto_sort: false}});
  for (const name of ['bulk-one.txt', 'bulk-two.txt']) {
    const file = path.join(env.stash, 'Inbox', name);
    fs.writeFileSync(file, 'Synthetic bulk import fixture');
    const old = new Date(Date.now() - 3_600_000); fs.utimesSync(file, old, old);
  }
  await page.request.post('/api/library/rescan', {headers: {Origin: env.publicUrl}});
  await page.goto('/inbox');
  await expect(page.getByRole('checkbox', {name: 'Select bulk-one.txt', exact: true})).toBeVisible();
  await page.getByRole('checkbox', {name: 'Select bulk-one.txt', exact: true}).check();
  await page.getByRole('button', {name: 'Import selected (1)', exact: true}).click();
  await page.getByRole('alertdialog').getByRole('button', {name: 'Import selected', exact: true}).click();
  await expect(page.getByRole('checkbox', {name: 'Select bulk-one.txt', exact: true})).toHaveCount(0);
  await expect(page.getByRole('checkbox', {name: 'Select bulk-two.txt', exact: true})).toBeVisible();
  expect(fs.existsSync(path.join(env.stash, 'Inbox', 'bulk-two.txt'))).toBe(true);
});

test('background traffic cannot keep private pages open after fifteen idle minutes', async ({page, request}) => {
  // Keep the suite's owner session and shared passkey independent of this lock cycle.
  await pacePasskeyFlow();
  await VirtualAuthenticator.attach(page);
  await page.goto('/settings/security');
  const [response] = await Promise.all([
    page.waitForResponse(response => response.url().endsWith('/api/me/passkeys/finish')),
    page.getByRole('button', {name: 'Add a passkey', exact: true}).click(),
  ]);
  expect(response.ok()).toBe(true);
  const passkey = await response.json() as {id: string};
  const headers = {Origin: env.publicUrl};
  try {
    await page.context().clearCookies();
    await page.goto('/login');
    await page.getByRole('button', {name: 'Sign in with a passkey', exact: true}).click();
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByRole('heading', {name: 'Home', exact: true})).toBeVisible();
    try {
      await checkIdleLock(page);
    } finally {
      await page.request.post('/api/auth/logout', {headers, data: {}});
    }
  } finally {
    // The request fixture still has the original owner's cookie, even if unlock failed.
    expect((await request.delete(`/api/me/passkeys/${encodeURIComponent(passkey.id)}`, {headers})).ok()).toBe(true);
  }
});

async function checkIdleLock(page: Page) {
  // Age only this browser to three seconds before the real fifteen-minute deadline.
  const response = await page.request.get('/api/me/sessions');
  expect(response.status()).toBe(200);
  const sessions = await response.json() as {id: string; current: boolean; kind: string}[];
  const current = sessions.find(session => session.current && session.kind === 'cookie');
  if (!current || !/^[a-f0-9]{64}$/.test(current.id)) throw new Error('Expected the current browser session');
  const changed = execFileSync('sqlite3', [path.join(env.config, 'popcornstash.db')], {
    input: `UPDATE sessions SET last_activity_at = unixepoch() - 897 WHERE kind = 'cookie' AND id = '${current.id}'; SELECT changes();`,
    encoding: 'utf8',
  });
  expect(changed.trim()).toBe('1');
  await page.goto('/');
  await expect(page.getByRole('heading', {name: 'Home', exact: true})).toBeVisible();
  expect((await page.request.get('/api/me')).status()).toBe(200);
  await expect(page).toHaveURL(/\/login/, {timeout: 10000});
  await expect(page.getByRole('heading', {level: 1, name: 'Stash locked', exact: true})).toBeVisible();
  await expect(page.getByText(/upload or share the files again/i)).toHaveCount(0);
  const unlock = page.getByRole('button', {name: 'Unlock with a passkey', exact: true});
  await expect(unlock).toBeVisible();
  await expect(page.getByRole('heading', {name: 'Home', exact: true})).toHaveCount(0);
  expect((await page.request.get('/api/me')).status()).toBe(401);
  // Exercise the lock screen itself. A fresh navigation would reset the idle gate.
  await unlock.click();
  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByRole('heading', {name: 'Home', exact: true})).toBeVisible();
  const me = await page.request.get('/api/me');
  expect(me.status()).toBe(200);
  expect(await me.json()).toMatchObject({role: 'owner'});
}

test.describe('idle file warning', () => {
  // No suite cookies or real activity, upload, cancellation or logout requests.
  test.use({storageState: {cookies: [], origins: []}, serviceWorkers: 'block'});

  async function openFixture(page: Page, path: string) {
    const calls: string[] = [];
    const state = {
      authenticated: true, user: {id: 'first', display_name: 'Fixture', role: 'member'},
      passkeys_ready: true, server_time: 1000, idle_expires_at: 1077,
    };
    await page.route('**/api/**', route => {
      const url = new URL(route.request().url()).pathname;
      calls.push(url);
      if (url === '/api/auth/state') return route.fulfill({json: state});
      if (url === '/api/auth/activity') {
        state.server_time = 1017;
        state.idle_expires_at = 1917;
        return route.fulfill({json: state});
      }
      if (url === '/api/uploads') return route.fulfill({json: {id: 'part', chunk_size: 1024, received: 0}});
      if (url === '/api/libraries') return route.fulfill({json: {libraries: []}});
      if (url === '/api/downloads' || url === '/api/inbox') return route.fulfill({json: {items: []}});
      return route.fulfill({status: 204});
    });
    await page.clock.install({time: new Date('2026-01-01T00:00:00Z')});
    await page.clock.pauseAt(new Date('2026-01-01T00:01:00Z'));
    await page.goto(path);
    await expect(page.getByRole('heading', {level: 1})).toBeVisible();
    const notice = page.locator('[data-toast-id]').filter({hasText: 'Stash locks within a minute'});
    return {calls, notice};
  }

  test('warns once for a running upload and clears it at lock despite synthetic input', async ({page}) => {
    const {calls, notice} = await openFixture(page, '/downloads');
    await page.route(/\/api\/uploads\/part\?offset=0$/, async route => {
      await page.waitForURL(/\/login/);
      await route.abort('aborted');
    });
    await Promise.all([
      page.waitForRequest(/\/api\/uploads\/part\?offset=0$/),
      page.locator('input[type=file]:not([accept])').setInputFiles({
        name: 'synthetic.bin', mimeType: 'application/octet-stream', buffer: Buffer.from('test'),
      }),
    ]);
    await expect(page.getByRole('progressbar', {name: 'synthetic.bin progress'})).toBeVisible();
    expect(await page.evaluate(() => localStorage.getItem('popcornstash.uploads.v1'))).toContain('part');
    await page.clock.runFor(16_999);
    await expect(notice).toHaveCount(0);
    await page.clock.fastForward(1);
    await expect(notice).toBeVisible();
    await page.evaluate(() => window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Shift'})));
    await page.clock.fastForward(60_000);
    await expect(page.getByRole('heading', {name: 'Stash locked'})).toBeVisible();
    await expect(page.getByText(/upload or share the files again/i)).toBeVisible();
    await expect(page.locator('body')).not.toContainText('synthetic.bin');
    await expect(page.locator('[data-toast-id]')).toHaveCount(0);
    await expect(notice).toHaveCount(0);
    expect(await page.evaluate(() => localStorage.getItem('popcornstash.uploads.v1'))).toBeNull();
    expect(calls).not.toContain('/api/auth/activity');
    expect(calls).not.toContain('/api/auth/logout');
  });

  test('withdraws when another tab clears the last remembered upload', async ({page}) => {
    const {calls, notice} = await openFixture(page, '/share?failed=files');
    await page.clock.fastForward(17_000);
    await expect(notice).toHaveCount(0);
    await page.evaluate(() => {
      const key = 'popcornstash.uploads.v1';
      localStorage.setItem(key, JSON.stringify([{
        userId: 'first', fileKey: 'fixture.bin|4|1', name: 'fixture.bin', size: 4, uploadId: 'part', savedAt: Date.now(),
      }]));
      window.dispatchEvent(new StorageEvent('storage', {key}));
    });
    await expect(notice).toBeVisible();
    await page.evaluate(() => {
      const key = 'popcornstash.uploads.v1';
      localStorage.removeItem(key);
      window.dispatchEvent(new StorageEvent('storage', {key}));
    });
    await expect(notice).toHaveCount(0);
    await page.clock.fastForward(60_000);
    await expect(page.getByRole('heading', {name: 'Stash locked'})).toBeVisible();
    await expect(page.getByText(/upload or share the files again/i)).toHaveCount(0);
    expect(calls).not.toContain('/api/auth/activity');
  });

  test('warns for a pending share alone and withdraws after acknowledged input', async ({page}) => {
    const {calls, notice} = await openFixture(page, '/share?failed=files');
    await page.evaluate(async () => {
      const cache = await caches.open('popcornstash-shared-files-v1');
      const id = crypto.randomUUID();
      const key = `/shared-files/${id}/0`;
      await cache.put(key, new Response('test'));
      await cache.put(`/shared-files/${id}/share.json`, Response.json({
        id, savedAt: Date.now(), files: [{key, name: 'fixture.bin', size: 4, type: 'text/plain', lastModified: 1}],
      }));
    });
    await page.clock.fastForward(17_000);
    await expect(notice).toBeVisible();
    await page.keyboard.press('Shift');
    await expect(notice).toHaveCount(0);
    await page.clock.fastForward(60_000);
    await expect(page).toHaveURL(/\/share/);
    expect(calls.filter(url => url === '/api/auth/activity')).toHaveLength(1);
  });
});

test.describe('Inbox confirmation', () => {
  test.use({storageState: {cookies: [], origins: []}, serviceWorkers: 'block'});

  test('rechecks live arrivals, silent replacements and Trash removals before any write', async ({page}) => {
    const file = (id: string) => ({
      id, title: id, rel_path: `Inbox/${id}.txt`, size: 12, kind: 'other', category: 'other',
      status: 'needs_review', source_download_id: null, suggestion: null,
    });
    const items = [file('one'), file('two')];
    const writes: unknown[] = [];
    await page.route('**/api/**', route => {
      const request = route.request();
      const url = new URL(request.url()).pathname;
      if (url === '/api/auth/state') return route.fulfill({json: {
        authenticated: true, user: {id: 'fixture', display_name: 'Fixture', role: 'owner'}, passkeys_ready: true,
      }});
      if (url === '/api/auth/activity') return route.fulfill({json: {server_time: 1000, idle_expires_at: 1900}});
      if (url === '/api/libraries') return route.fulfill({json: {libraries: []}});
      if (url === '/api/downloads') return route.fulfill({json: {items: []}});
      if (url === '/api/inbox') return route.fulfill({json: {items, ignored: []}});
      if (url.startsWith('/api/inbox/')) {
        writes.push([url, request.postDataJSON()]);
        return route.fulfill({json: {completed: [], failed: []}});
      }
      return route.fulfill({status: 204});
    });
    await page.addInitScript(() => {
      Object.defineProperty(window, 'EventSource', {value: class extends EventTarget {
        constructor() {
          super();
          window.addEventListener('fixture-arrival', () =>
            this.dispatchEvent(new MessageEvent('inbox', {data: JSON.stringify({count: 3})})));
        }
        close() {}
      }});
    });
    await page.goto('/inbox');
    const button = (name: string) => page.getByRole('button', {name, exact: true});
    const dialog = page.getByRole('alertdialog');
    const confirm = async (label: string) => {
      await dialog.getByRole('button', {name: label, exact: true}).click();
      await expect(dialog).toHaveCount(0);
    };
    await button('Accept all suggestions').click();
    await expect(dialog).toContainText('Accept all 2 suggestions?');
    items.push(file('three'));
    await page.evaluate(() => window.dispatchEvent(new Event('fixture-arrival')));
    await expect(page.locator('[data-inbox-id="three"]')).toBeAttached();
    await expect(dialog).toContainText('Accept all 2 suggestions?');
    await confirm('Accept all');
    await expect(page.locator('[data-toast-id]').filter({hasText: 'Inbox changed. Nothing moved.'}).first()).toBeVisible();
    expect(writes).toEqual([]);

    await button('Select matching (3)').click();
    await button('Import selected (3)').click();
    await expect(dialog).toBeVisible();
    items[0] = {...file('one'), rel_path: 'Inbox/replaced.txt'};
    await confirm('Import selected');
    await expect(page.getByRole('checkbox', {name: 'Select replaced.txt'})).toBeChecked();
    expect(writes).toEqual([]);

    await button('Delete selected (3)').click();
    await expect(dialog).toBeVisible();
    items.pop();
    await confirm('Move to Trash');
    await expect(button('Delete selected (2)')).toBeVisible();
    expect(writes).toEqual([]);

    await button('Import selected (2)').click();
    await expect(dialog).toBeVisible();
    items.push(file('four'));
    await confirm('Import selected');
    expect(writes).toEqual(['one', 'two'].map(id => [`/api/inbox/${id}`, {action: 'accept', place: 'other_files'}]));
  });
});
