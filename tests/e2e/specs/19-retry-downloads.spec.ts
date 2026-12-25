import {expect, test, type Page} from '@playwright/test';
import {env, signInWithPasskey} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

const failed = {
  id: 'retry-fixture', kind: 'http', name: 'Test transfer', source: 'https://example.org/video',
  state: 'failed', error: 'Network unavailable.', progress: 0, total_bytes: null, done_bytes: 0,
  down_bps: 0, up_bps: 0, peers: null, eta_s: null, created_at: 1, completed_at: null, item_ids: [], destinations: [],
};

test('a missing file asks for a new link and a stale row cannot silently resubmit', async ({page}) => {
  const requests: string[] = [];
  const missing = {...failed, id: 'missing', name: 'Missing file', error: 'The file is not on the server any more (410).'};
  await page.route(url => url.pathname.startsWith('/api/downloads'), route => {
    if (route.request().method() === 'GET') return route.fulfill({json: {items: [missing, failed]}});
    requests.push(route.request().method() + ' ' + new URL(route.request().url()).pathname);
    return route.fulfill({status: 404, json: {error: {code: 'not_found', message: 'This entry is gone.'}}});
  });
  await page.goto('/downloads');
  await expect(page.getByText(/The file isn’t at this address. Add a new link/)).toBeVisible();
  const retry = page.getByRole('button', {name: 'Retry', exact: true});
  await expect(retry).toHaveCount(1);
  await retry.click();
  await expect(page.locator('[data-toast-id]').filter({hasText: 'This entry is gone.'})).toBeVisible();
  expect(requests).toEqual(['POST /api/downloads/retry-fixture/resume']);
});

test('retrying a failed magnet keeps its destination and shows both entries when removal fails', async ({page}) => {
  const magnet = {...failed, kind: 'torrent', library_id: 'fixture', source: 'magnet:?xt=urn:btih:fixture'};
  const posted: unknown[] = [];
  const removed: URL[] = [];
  await page.route(url => url.pathname.startsWith('/api/downloads'), route => {
    const request = route.request();
    if (request.method() === 'GET') return route.fulfill({json: {items: [magnet]}});
    if (request.url().endsWith('/resume')) {
      return route.fulfill({status: 409, json: {error: {code: 'conflict', message: 'This download cannot be resumed. Add it again.'}}});
    }
    if (request.method() === 'DELETE') {
      removed.push(new URL(request.url()));
      return route.fulfill({status: 503, json: {error: {code: 'unavailable', message: 'Busy.'}}});
    }
    posted.push(request.postDataJSON());
    return route.fulfill({json: {...magnet, id: 'fresh', state: 'queued', error: null}});
  });
  await page.goto('/downloads');
  await page.getByRole('button', {name: 'Retry', exact: true}).click();
  await expect(page.locator('[data-toast-id]').filter({hasText: 'Couldn’t remove the previous entry.'})).toBeVisible();
  await expect(page.getByRole('list', {name: 'In progress', exact: true})).toContainText(magnet.name);
  await expect(page.getByRole('list', {name: 'Finished', exact: true})).toContainText(magnet.name);
  expect(posted).toEqual([{url: magnet.source, library_id: magnet.library_id}]);
  expect(removed).toHaveLength(1);
  expect(removed[0]?.pathname).toBe('/api/downloads/retry-fixture');
  expect(removed[0]?.searchParams.get('delete_files')).toBe('false');
});

const torrentBatch = ['one', 'two'].map(label => ({
  name: label + '.torrent', mimeType: 'application/x-bittorrent', buffer: Buffer.from('picker fixture'),
}));

test('a changed account refuses a whole multi-torrent selection before any further submission', async ({page}) => {
  const owner = await (await page.request.get('/api/me')).json() as {id: string};
  const attempts: (string | null)[] = [];
  await page.route('**/api/downloads/torrent', async route => {
    attempts.push(await route.request().headerValue('x-popcornstash-user'));
    await route.fulfill({status: 409, json: {error: {
      code: 'conflict', field: 'expected_user_id', message: 'The signed-in account changed.',
    }}});
  });
  await page.goto('/downloads');
  await page.locator('#downloads-torrent-input').setInputFiles(torrentBatch);
  await expect(page.locator('[data-toast-id]').filter({hasText: 'The signed-in account changed.'})).toBeVisible();
  expect(attempts).toEqual([owner.id]);
});

test('signing out in another tab aborts an in-flight torrent batch', async ({page, context}) => {
  await context.clearCookies();
  await signInWithPasskey(page);
  const peer = await context.newPage();
  await peer.goto('/downloads');
  let release!: () => void;
  const barrier = new Promise<void>(resolve => { release = resolve; });
  let count = 0;
  await page.route('**/api/downloads/torrent', async route => {
    count++;
    await barrier;
    await route.abort();
  });
  try {
    await page.goto('/downloads');
    const abort = page.waitForEvent('requestfailed', r => r.url().endsWith('/api/downloads/torrent'));
    await page.locator('#downloads-torrent-input').setInputFiles(torrentBatch);
    await expect.poll(() => count).toBe(1);
    await peer.getByRole('button', {name: 'Sign out', exact: true}).click();
    await expect(page.getByRole('heading', {name: 'Sign in', exact: true})).toBeVisible();
    await expect(peer).toHaveURL(/\/login/);
    await abort;
  } finally {
    release();
    await page.unrouteAll({behavior: 'wait'});
    await peer.close();
  }
  expect(count).toBe(1);
});

test.describe('file handoff ownership', () => {
  test.use({storageState: {cookies: [], origins: []}, serviceWorkers: 'block', viewport: {width: 1280, height: 800}});

  async function openFixture(page: Page) {
    const account = {id: 'first'};
    const attempts: (string | null)[] = [];
    await page.route('**/api/**', async route => {
      const path = new URL(route.request().url()).pathname;
      if (path === '/api/auth/state') return route.fulfill({json: {
        authenticated: true, user: {id: account.id, display_name: account.id, role: 'member'}, passkeys_ready: true,
      }});
      if (path === '/api/auth/activity') return route.fulfill({json: {server_time: 1000, idle_expires_at: 1900}});
      if (path === '/api/libraries') return route.fulfill({json: {libraries: []}});
      if (path === '/api/downloads' || path === '/api/inbox') return route.fulfill({json: {items: []}});
      if (path === '/api/downloads/torrent') {
        attempts.push(await route.request().headerValue('x-popcornstash-user'));
        return route.fulfill({status: 409, json: {error: {code: 'conflict', message: 'Fixture received.'}}});
      }
      return route.fulfill({status: 204});
    });
    await page.goto('/share?failed=files');
    await expect(page.getByText('first', {exact: true})).toBeVisible();
    return {account, attempts};
  }

  test('an account switch stops a delayed folder read and a fresh drop submits once', async ({page}) => {
    const {account, attempts} = await openFixture(page);
    const folder = await page.evaluateHandle(() => {
      type Finish = (batch: unknown[]) => void;
      let finish: Finish | undefined;
      let reads = 0;
      const reader = {readEntries(done: Finish) {
        if (finish) done([]);
        else finish = done;
      }};
      const entry = {name: 'folder', isDirectory: true, createReader: () => reader};
      const items = [{kind: 'file', webkitGetAsEntry: () => entry}];
      window.dispatchEvent(Object.assign(new Event('drop'), {dataTransfer: {types: ['Files'], items}}));
      return {
        release: () => finish!([{
          name: 'old.torrent', isFile: true,
          file(done: (file: File) => void) {
            reads++;
            done(new File(['old'], 'old.torrent'));
          },
        }]),
        reads: () => reads,
      };
    });
    account.id = 'second';
    await page.evaluate(() => window.dispatchEvent(new Event('focus')));
    await expect(page.getByText('second', {exact: true})).toBeVisible();
    await folder.evaluate(drop => drop.release());
    expect(await folder.evaluate(drop => drop.reads())).toBe(0);
    await folder.dispose();
    await expect(page).toHaveURL(/\/share\?failed=files$/);

    await page.evaluate(() => {
      const dataTransfer = new DataTransfer();
      dataTransfer.items.add(new File(['new'], 'new.torrent'));
      window.dispatchEvent(new DragEvent('drop', {dataTransfer}));
    });
    await expect(page.locator('[data-toast-id]').filter({hasText: 'Fixture received.'})).toBeVisible();
    expect(await page.evaluate(() => history.state.usr)).toMatch(/^[a-f0-9-]{36}$/);
    expect(attempts).toEqual(['second']);
  });

  test('a rejected shared torrent keeps its cached copy and stays out of history state', async ({page}) => {
    const {attempts} = await openFixture(page);
    const {id, key} = await page.evaluate(async () => {
      const cache = await caches.open('popcornstash-shared-files-v1');
      const id = crypto.randomUUID();
      const key = `/shared-files/${id}/0`;
      await cache.put(key, new Response('test'));
      await cache.put(`/shared-files/${id}/share.json`, Response.json({
        id, savedAt: Date.now(), files: [{key, name: 'fixture.torrent', size: 4, type: 'application/x-bittorrent', lastModified: 1}],
      }));
      return {id, key};
    });
    await page.goto(`/share?files=${id}`);
    await page.getByRole('button', {name: 'Upload to Downloads'}).click();
    await expect(page.locator('[data-toast-id]').filter({hasText: 'Fixture received.'})).toBeVisible();
    expect(attempts).toEqual(['first']);
    expect(await page.evaluate(() => history.state.usr)).toMatch(/^[a-f0-9-]{36}$/);
    expect(await page.evaluate(async key => (await caches.match(key))?.text(), key)).toBe('test');
  });
});
