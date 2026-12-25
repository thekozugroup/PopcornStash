/**
 * Browser uploads: from the Downloads page and by dropping files anywhere.
 * Each upload shows progress, passes through Downloads/Completed, is sorted,
 * and shows up in the library.
 */
import fs from 'node:fs';
import path from 'node:path';
import {sortedFromCompleted} from '../helpers/share';
import {expect, test, type Page} from '@playwright/test';
import {LIBRARY, apiJson, env, exists, expectNotClipped, findItem, libraryPath, signInWithPasskey, stashPath} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

function uploadRow(page: Page, section: 'In progress' | 'Finished', name: string) {
  return page.getByRole('list', {name: section, exact: true}).getByRole('listitem')
    .filter({has: page.getByText(name, {exact: true})});
}

async function expectUploadToast(page: Page, message: string) {
  // Astryx also announces the message in a separate screen-reader live region.
  const toast = page.locator('[data-toast-id]').filter({has: page.getByText(message, {exact: true})});
  await expect(toast).toHaveCount(1);
  await expect(toast.getByText(message, {exact: true})).toBeVisible();
}

/** Keep the first chunk in flight until the visible state and progress have been checked. */
async function expectUploading(page: Page, name: string, start: () => Promise<void>) {
  let release!: () => void;
  const checked = new Promise<void>(resolve => { release = resolve; });
  await page.route(/\/api\/uploads\/[^/]+\?offset=0$/, async route => {
    await checked;
    await route.continue();
  }, {times: 1});
  try {
    await start();
    const row = uploadRow(page, 'In progress', name);
    await expect(row.getByText(name, {exact: true})).toBeVisible();
    await expect(row.getByText('Uploading', {exact: true})).toBeVisible();
    await expect(row.getByRole('progressbar', {name: `${name} progress`, exact: true})).toBeVisible();
  } finally {
    release();
  }
}

async function expectSortedUpload(page: Page, name: string, library = 'Movies', libraryId: string = LIBRARY.movies) {
  const row = uploadRow(page, 'Finished', name);
  const done = row.getByText(`In ${library}`, {exact: true});
  await expect(done).toBeVisible({timeout: 30_000});
  await expect(done.getByRole('link', {name: library, exact: true})).toHaveAttribute('href', libraryPath(libraryId));
  await expect(row.getByText('Upload', {exact: true})).toBeVisible();

  type Upload = {id: string; name: string; library_id?: string | null; item_ids: string[]; destinations: unknown[]};
  const {items} = await apiJson<{items: Upload[]}>(page.request, '/api/downloads?state=all');
  const matches = items.filter(download => download.name === name);
  expect(matches).toHaveLength(1);
  const download = matches[0]!;
  expect(download).toMatchObject({kind: 'upload', state: 'sorted', progress: 1});
  expect(download.item_ids).toEqual([expect.any(String)]);
  expect(download.destinations).toEqual([{place: 'library', library_id: libraryId, count: 1}]);

  // Flat imports keep the original basename directly inside the source download's folder.
  const item = await apiJson<{rel_path: string}>(page.request, `/api/items/${download.item_ids[0]}`);
  expect(item).toMatchObject({source_download_id: download.id, library_id: libraryId, status: 'ready'});
  const files = fs.readdirSync(stashPath(library), {withFileTypes: true})
    .filter(entry => entry.isDirectory())
    .map(entry => `${library}/${entry.name}/${name}`)
    .filter(exists);
  expect(files).toEqual([item.rel_path]);
  expect(exists(`Downloads/Completed/${name}`)).toBe(false);
  return download;
}

test('a video uploaded from the Downloads page is sorted into Movies', async ({page}) => {
  const name = 'Sunset.Drive.2020.720p.WEB.mp4';
  await page.goto('/downloads');
  await expect(page.getByRole('heading', {level: 1, name: 'Downloads'})).toBeVisible();

  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await expectUploading(page, name, async () => (await chooser).setFiles(path.join(env.files, name)));

  // Then it is finished, moved through Downloads/Completed and sorted: the row names the library.
  const download = await expectSortedUpload(page, name);
  expect(sortedFromCompleted(name), 'the sorter took the upload from Downloads/Completed').toBe(true);
  expect(fs.readdirSync(path.join(env.stash, '.popcornstash', 'uploads'))).toEqual([]);

  // Nothing is in progress any more, and the page says so in a padded panel.
  await expectNotClipped(page.getByText('Nothing is downloading right now.', {exact: false}));

  const item = await findItem(page.request, 'Sunset Drive', '&category=movie');
  expect(download.item_ids[0]).toBe(item.id);
  await page.goto(libraryPath(LIBRARY.movies));
  await expect(page.getByRole('list', {name: 'Recently added', exact: true}).getByRole('link', {name: /^Sunset Drive 2020/})).toBeVisible();
  await page.getByRole('link', {name: 'See all, Recently added', exact: true}).click();
  await expect(page.getByRole('list', {name: 'Movies', exact: true}).getByRole('link', {name: /^Sunset Drive 2020/})).toBeVisible();
});

test('files dropped anywhere in the app are uploaded and sorted', async ({page}) => {
  const name = 'Kite.Festival.2021.1080p.WEB.mp4';
  await page.goto(libraryPath(LIBRARY.movies));
  await expect(page.getByRole('heading', {level: 1, name: 'Movies'})).toBeVisible();

  const bytes = fs.readFileSync(path.join(env.files, name)).toString('base64');
  const transfer = await page.evaluateHandle(
    ({bytes, name}) => {
      const data = Uint8Array.from(atob(bytes), char => char.charCodeAt(0));
      const dt = new DataTransfer();
      dt.items.add(new File([data], name, {type: 'video/mp4', lastModified: Date.now()}));
      return dt;
    },
    {bytes, name},
  );
  // Dragging files over the window shows the drop overlay.
  await page.getByRole('main').dispatchEvent('dragenter', {dataTransfer: transfer});
  await page.getByRole('main').dispatchEvent('dragover', {dataTransfer: transfer});
  await expect(page.getByRole('heading', {name: 'Drop to upload'})).toBeVisible();
  await expectUploading(page, name, async () => {
    await page.getByRole('main').dispatchEvent('drop', {dataTransfer: transfer});
    await expect(page).toHaveURL(/\/downloads$/);
    await expect(page.getByRole('heading', {name: 'Drop to upload'})).toBeHidden();
  });
  await expectSortedUpload(page, name);
  expect(sortedFromCompleted(name)).toBe(true);

  await page.goto('/');
  await expect(page.getByRole('region', {name: 'Movies', exact: true}).getByRole('link', {name: /^Kite Festival 2021/})).toBeVisible();
});

test('a paused upload keeps showing what the server already has', async ({page}) => {
  // Big enough that the first 16 MiB chunk is still on its way when it is paused.
  const name = 'Family archive.zip';
  const file = path.join(env.files, name);
  fs.writeFileSync(file, Buffer.alloc(40_000_000, 7));
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', {
    offline: false,
    latency: 20,
    downloadThroughput: -1,
    uploadThroughput: 2 * 1024 * 1024,
  });

  await page.goto('/downloads');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles(file);
  const row = uploadRow(page, 'In progress', name);
  const sentMb = async () => {
    const match = /([\d.]+) MB of 40 MB/.exec(await row.innerText());
    return match ? Number(match[1]) : 0;
  };
  await expect.poll(sentMb, {timeout: 20_000}).toBeGreaterThan(3);

  // The row switches to Paused before the browser learns how much of the chunk arrived.
  const [status] = await Promise.all([
    page.waitForResponse(async response => response.request().method() === 'GET'
      && /\/api\/uploads\/[^/]+$/.test(response.url()) && response.ok() && (await response.json()).received > 0),
    row.getByRole('button', {name: `Pause ${name}`, exact: true}).click(),
  ]);
  const partial = await status.json();
  expect(partial).toMatchObject({filename: name, state: 'receiving'});
  expect(partial.received).toBeGreaterThan(2_000_000);
  await expect(row.getByText('Paused', {exact: true})).toBeVisible();
  await expect(row.getByRole('button', {name: `Resume ${name}`, exact: true})).toBeEnabled();
  // Not back to 0 B: the part of the chunk that arrived is kept and counted.
  await expect.poll(sentMb).toBeGreaterThan(2);
  await expect.poll(sentMb).toBeCloseTo(partial.received / 1_000_000, 1);
  expect(await row.innerText()).not.toContain('0 B of 40 MB');

  await cdp.send('Network.emulateNetworkConditions', {offline: false, latency: 0, downloadThroughput: -1, uploadThroughput: -1});
  await row.getByRole('button', {name: `More for ${name}`, exact: true}).click();
  await page.getByRole('menuitem', {name: 'Cancel upload…'}).click();
  await page.getByRole('alertdialog').getByRole('button', {name: 'Cancel upload'}).click();
  await expect(row).toBeHidden();
  await expect(page.getByText(name, {exact: true})).toHaveCount(0);
  await expect.poll(() => fs.readdirSync(path.join(env.stash, '.popcornstash', 'uploads'))).toEqual([]);
  fs.rmSync(file);
});


test('matching file metadata cannot splice different bytes into an interrupted upload', async ({page}) => {
  const name = 'Reselected.txt';
  const modified = 1_700_000_000_000;
  const file = path.join(env.files, name);
  const headers = {Origin: new URL(env.publicUrl).origin};
  const user = await apiJson<{id: string}>(page.request, '/api/me');
  const created = await page.request.post('/api/uploads', {headers, data: {filename: name, size: 8}});
  expect(created.status()).toBe(200);
  const {id} = await created.json();
  const url = `/api/uploads/${id}`;
  const first = await page.request.put(url + '?offset=0', {headers, data: Buffer.from('good')});
  expect(await first.json()).toMatchObject({received: 4});
  await page.goto('/downloads');
  await page.evaluate(record => localStorage.setItem('popcornstash.uploads.v1',
    JSON.stringify([{...record, savedAt: Date.now()}])), {
    userId: user.id, fileKey: `${name}|8|${modified}`, name, size: 8, uploadId: id,
    sharedKey: '/shared-files/aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa/0',
  });
  const writes: string[] = [];
  page.on('request', request => {
    const {pathname, search} = new URL(request.url());
    if (pathname.startsWith('/api/uploads') && request.method() !== 'GET') writes.push(pathname + search);
  });
  const loaded = page.waitForResponse(response => response.request().method() === 'GET' && new URL(response.url()).pathname === url);
  await page.reload();
  await loaded;
  const row = uploadRow(page, 'In progress', name);
  async function choose(bytes: string) {
    fs.writeFileSync(file, bytes, {flag: 'wx'});
    fs.utimesSync(file, modified / 1000, modified / 1000);
    const picker = page.waitForEvent('filechooser');
    await row.getByRole('button', {name: 'Choose file'}).click();
    await (await picker).setFiles(file);
  }
  try {
    await choose('evilmore');
    await expect(row.getByText(/The contents differ/)).toBeVisible();
    expect(writes).toEqual([url + '/verify']);
    expect(await apiJson(page.request, url)).toMatchObject({state: 'receiving', received: 4});
    fs.unlinkSync(file);
    await choose('goodmore');
    await expect.poll(() => apiJson(page.request, url)).toMatchObject({state: 'complete', received: 8});
    expect(writes).toEqual([url + '/verify', url + '/verify', url + '?offset=4', url + '/complete']);
  } finally {
    fs.rmSync(file, {force: true});
  }
});

test('bytes accepted from a second client before the original PUT cannot be spliced into the original file', async ({page}) => {
  const name = 'Contended.txt';
  const headers = {Origin: new URL(env.publicUrl).origin};
  let path = '';
  const writes: string[] = [];
  await page.route(/\/api\/uploads\/[^/]+\?offset=0$/, async route => {
    path = new URL(route.request().url()).pathname;
    const competing = await page.request.put(path + '?offset=0', {headers, data: Buffer.from('other')});
    expect(await competing.json()).toMatchObject({received: 5});
    await route.continue();
  }, {times: 1});
  page.on('request', request => {
    const {pathname, search} = new URL(request.url());
    if (pathname.startsWith('/api/uploads/') && request.method() !== 'GET') writes.push(pathname + search);
  });
  await page.goto('/downloads');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles({name, mimeType: 'text/plain', buffer: Buffer.from('original')});
  try {
    const row = uploadRow(page, 'In progress', name);
    await expect(row.getByText(/The contents differ/)).toBeVisible();
    expect(writes).toEqual([path + '?offset=0', path + '/verify']);
    expect(await apiJson(page.request, path)).toMatchObject({state: 'receiving', received: 5});
  } finally {
    if (path) await page.request.delete(path, {headers});
  }
});

test('a parked upload survives reload with a status check and no second transfer', async ({page}) => {
  const name = 'Pending.txt';
  let state = 'publishing';
  const writes: string[] = [];
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.pathname.startsWith('/api/uploads') && request.method() !== 'GET') writes.push(url.pathname + url.search);
  });
  await page.route('**/api/uploads', route => route.fulfill({json: {id: 'parked', chunk_size: 16777216, received: 0}}));
  await page.route('**/api/uploads/parked?offset=0', route => route.fulfill({json: {received: 4}}));
  await page.route('**/api/uploads/parked/complete', route => route.fulfill({status: 503}));
  await page.route('**/api/uploads/parked', route => route.fulfill({
    json: {id: 'parked', filename: name, size: 4, received: 4, state,
      error: state === 'publishing' ? 'Check free space. The server will retry.' : undefined},
  }));
  await page.goto('/downloads');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles({name, mimeType: 'text/plain', buffer: Buffer.from('test')});
  const row = uploadRow(page, 'In progress', name);
  await expect(row.getByText('Finishing upload')).toBeVisible();
  await page.reload();
  await expect(row.getByText('Check free space. The server will retry.')).toBeVisible();
  await expect(row.getByRole('button')).toHaveCount(1);
  state = 'complete';
  await row.getByRole('button', {name: 'Check status of ' + name}).click();
  await expect(row).toHaveCount(0);
  expect(writes).toEqual(['/api/uploads', '/api/uploads/parked?offset=0', '/api/uploads/parked/complete']);
  expect(await page.evaluate(() => localStorage.getItem('popcornstash.uploads.v1') ?? '')).not.toContain('parked');
});

test('another same-size completion leaves the original upload visible until its own receipt confirms it', async ({page}) => {
  const name = 'Awaiting.txt';
  const requests: string[] = [];
  let state = 'publishing';
  await page.route(/\/api\/uploads(?:\/.*)?$/, route => {
    const req = route.request();
    const url = new URL(req.url());
    const path = url.pathname.slice('/api/uploads'.length) + url.search;
    requests.push(`${req.method()} ${url.pathname}${url.search}`);
    if (!path) return route.fulfill({json: {id: 'original', chunk_size: 16777216, received: 0}});
    if (path === '/original?offset=0') return route.fulfill({json: {received: 4}});
    if (path === '/original/complete') return route.fulfill({
      json: {id: 'other', name, kind: 'upload', state: 'sorted', total_bytes: 4, done_bytes: 4},
    });
    if (path === '/original' && req.method() === 'GET') return route.fulfill({
      json: {id: 'original', filename: name, size: 4, received: 4, state},
    });
    return route.abort();
  });
  await page.goto('/downloads');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles({name, mimeType: 'text/plain', buffer: Buffer.from('test')});
  const row = uploadRow(page, 'In progress', name);
  await expect(row.getByText('Finishing upload')).toBeVisible();
  await expect(uploadRow(page, 'Finished', name)).toHaveCount(0);
  state = 'complete';
  await row.getByRole('button', {name: 'Check status of ' + name}).click();
  await expect(row).toHaveCount(0);
  expect(requests.filter(path => !path.startsWith('GET'))).toEqual([
    'POST /api/uploads', 'PUT /api/uploads/original?offset=0', 'POST /api/uploads/original/complete',
  ]);
  expect(requests.filter(path => path === 'GET /api/uploads/original').length).toBeGreaterThanOrEqual(2);
  expect(requests.some(path => path.includes('other'))).toBe(false);
});

test('an uncertain chosen upload moves immediately after interruption while automatic sorting remains available', async ({page}) => {
  await page.goto('/downloads');
  const made = await page.request.post('/api/libraries', {headers: {Origin: new URL(env.publicUrl).origin}, data: {
    name: 'Test movies', icon: 'film', content_type: 'video', structure: 'one_offs', claims: [],
    folder: {mode: 'new', name: 'Test movies'},
  }});
  expect(made.status()).toBe(201);
  const library = await made.json();
  await page.reload();
  // The existing library claim is unchanged; the selection applies only to this upload.
  const picker = page.getByRole('combobox', {name: 'Where it goes'});
  await picker.click();
  await page.getByRole('option', {name: 'Test movies', exact: true}).click();
  const bytes = fs.readFileSync(path.join(env.files, 'Sunset.Drive.2020.720p.WEB.mp4'));
  const chosenFile = path.join(env.files, 'Chosen.Dawn.1080p.WEB.mp4');
  fs.writeFileSync(chosenFile, bytes);
  let uploadId = '';
  await page.route(/\/api\/uploads\/[^/]+\?offset=\d+$/, route => route.abort());
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles(chosenFile);
  await expect.poll(async () => {
    const stored = await page.evaluate(() => JSON.parse(localStorage.getItem('popcornstash.uploads.v1') ?? '[]'));
    uploadId = stored.find((v: {name: string}) => v.name === 'Chosen.Dawn.1080p.WEB.mp4')?.uploadId ?? '';
    return uploadId;
  }).not.toBe('');
  await page.reload();
  await page.unroute(/\/api\/uploads\/[^/]+\?offset=\d+$/);
  // After a reload the form returns to automatic, while the interrupted file keeps Test movies.
  const resume = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await resume).setFiles(chosenFile);
  const chosen = await expectSortedUpload(page, path.basename(chosenFile), 'Test movies', library.id);
  expect(chosen.library_id).toBe(library.id);
  // A fresh upload follows the default movie claim.
  const auto = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await auto).setFiles({name: 'Automatic.Dawn.2021.mp4', mimeType: 'video/mp4', buffer: bytes});
  await expectSortedUpload(page, 'Automatic.Dawn.2021.mp4');
  await picker.click();
  await page.getByRole('option', {name: 'Test movies', exact: true}).click();
  await page.screenshot({path: path.join(env.files, 'destination-desktop.png')});
  await page.setViewportSize({width: 390, height: 844});
  await expectNotClipped(picker);
  await page.screenshot({path: path.join(env.files, 'destination-phone.png')});
});

test('signing out in another tab stops a waiting upload before the next account can start it', async ({page, context}) => {
  // Exercise real sign-out in a fresh session. A service worker can bypass route mocks.
  await context.clearCookies();
  await signInWithPasskey(page);
  const peer = await context.newPage();
  await peer.goto('/downloads');
  await expect(peer.getByRole('button', {name: 'Sign out', exact: true})).toBeVisible();
  let release!: () => void;
  const held = new Promise<void>(resolve => { release = resolve; });
  const creates: string[] = [];
  await page.route('**/api/uploads', async route => {
    creates.push(route.request().postDataJSON().filename);
    await held;
    await route.abort();
  });
  try {
    await page.goto('/downloads');
    const chooser = page.waitForEvent('filechooser');
    await page.getByRole('button', {name: 'Upload files'}).click();
    await (await chooser).setFiles(['a.bin', 'b.bin', 'c.bin'].map(name => ({
      name, mimeType: 'application/octet-stream', buffer: Buffer.from('test'),
    })));
    await expect.poll(() => creates.length).toBe(2);
    await expect(uploadRow(page, 'In progress', 'c.bin')).toContainText('Waiting for the uploads ahead of it');
    await peer.getByRole('button', {name: 'Sign out', exact: true}).click();
    await expect(page.getByRole('heading', {name: 'Sign in', exact: true})).toBeVisible();
    await expect(peer).toHaveURL(/\/login/);
    expect((await peer.request.get('/api/me')).status()).toBe(401);
  } finally {
    release();
    await page.unrouteAll({behavior: 'wait'});
    await peer.close();
  }
  expect(creates.sort()).toEqual(['a.bin', 'b.bin']);
});

test('retry after a lost completion reply accepts the original server upload exactly once', async ({page}) => {
  const name = 'Test.Recovery.2021.mp4';
  const buffer = fs.readFileSync(path.join(env.files, 'Sunset.Drive.2020.720p.WEB.mp4'));
  const writes: string[] = [];
  page.on('request', request => {
    const pathname = new URL(request.url()).pathname;
    if (pathname.startsWith('/api/uploads') && request.method() === 'POST') writes.push(pathname);
  });
  // The real server commits the file. Lose only its response and fail the first status check.
  await page.route(/\/api\/uploads\/[^/]+\/complete$/, async route => {
    const response = await route.fetch();
    expect(response.ok()).toBe(true);
    await route.abort();
  }, {times: 1});
  await page.route(/\/api\/uploads\/[^/?]+$/, route => route.fulfill({status: 503}), {times: 1});
  await page.goto('/downloads');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', {name: 'Upload files'}).click();
  await (await chooser).setFiles({name, mimeType: 'video/mp4', buffer});
  const row = uploadRow(page, 'In progress', name);
  const [status] = await Promise.all([
    page.waitForResponse(response => response.request().method() === 'GET'
      && /\/api\/uploads\/[^/?]+$/.test(response.url()) && response.ok()),
    row.getByRole('button', {name: `Try ${name} again`}).click(),
  ]);
  const id = new URL(status.url()).pathname.split('/').pop();
  expect(await status.json()).toMatchObject({id, size: buffer.length, received: buffer.length, state: 'complete'});
  await expectUploadToast(page, 'Upload already finished.');
  await expect(row).toBeHidden();
  await expectSortedUpload(page, name);
  expect(writes).toEqual(['/api/uploads', `/api/uploads/${id}/complete`]);
});

for (const [status, message] of [
  [409, 'Upload already finished.'],
  [503, 'Could not confirm cancellation. Check Finished before uploading again.'],
  ['publishing', 'The server is already saving this upload. Check its status in Downloads.'],
] as const) {
  test(`cancelling after a lost completion reply reports the server outcome (${status})`, async ({page}) => {
    const name = 'cancel-test.bin';
    await page.route('**/api/uploads', route => route.fulfill({json: {id: 'test', chunk_size: 16777216, received: 0}}));
    await page.route('**/api/uploads/test?offset=0', route => route.fulfill({json: {received: 4}}));
    await page.route('**/api/uploads/test/complete', route => route.abort());
    await page.route('**/api/uploads/test', route => {
      if (route.request().method() === 'GET') return route.fulfill({status: 503});
      expect(route.request().method()).toBe('DELETE');
      if (status === 'publishing') return route.fulfill({status: 503,
        json: {error: {code: 'upload_publishing', message: 'The server is saving this upload.'}}});
      return route.fulfill({status});
    });
    await page.goto('/downloads');
    const chooser = page.waitForEvent('filechooser');
    await page.getByRole('button', {name: 'Upload files'}).click();
    await (await chooser).setFiles({name, mimeType: 'application/octet-stream', buffer: Buffer.from('test')});
    const row = uploadRow(page, 'In progress', name);
    await expect(row.getByText('Stopped', {exact: true})).toBeVisible();
    await row.getByRole('button', {name: `More for ${name}`}).click();
    await page.getByRole('menuitem', {name: 'Cancel upload…'}).click();
    const dialog = page.getByRole('alertdialog');
    await expect(dialog).toContainText('Finished files stay on the server.');
    const [response] = await Promise.all([
      page.waitForResponse(res => res.request().method() === 'DELETE' && res.url().endsWith('/api/uploads/test')),
      dialog.getByRole('button', {name: 'Cancel upload'}).click(),
    ]);
    expect(response.status()).toBe(status === 'publishing' ? 503 : status);
    await expectUploadToast(page, message);
    if (status === 'publishing') {
      await expect(row.getByText('Finishing upload')).toBeVisible();
      await expect(row.getByRole('button', {name: 'Check status of ' + name})).toBeVisible();
      expect(await page.evaluate(() => localStorage.getItem('popcornstash.uploads.v1'))).toContain('cancel-test.bin');
    } else {
      await expect(row).toBeHidden();
    }
  });
}
