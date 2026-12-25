/**
 * The Android share sheet (PWA share target).
 *
 * The manifest asks Android for links and for files. Chrome posts a share as
 * multipart form data to /share; the service worker keeps shared files on the
 * device and opens the share page, where the person checks them and uploads
 * them through Downloads like any other upload. A share without files keeps
 * the link flow. The kept copies are deleted once uploaded or cancelled, and
 * they wait for sign-in when nobody is signed in. On a device that several
 * people use, nothing one person shared carries over to the next one.
 */
import {readdirSync} from 'node:fs';
import {errors, expect, test, type Page, type Request} from '@playwright/test';
import {LIBRARY, apiJson, env, exists, stashPath} from '../helpers/env';
import {pacePasskeyFlow, VirtualAuthenticator} from '../helpers/passkeys';
import {
  makeClip,
  makePhoto,
  postShare,
  sortedFromCompleted,
  storedShareKeys,
  submitShareForm,
  withServiceWorker,
} from '../helpers/share';

test.use({storageState: async ({}, use) => use(env.ownerState)});

// Each signed-out tablet gets its own virtual passkey. Sharing a saved sign
// counter with earlier specs can make the server reject a valid sign-in.
const tabletTest = test.extend<{tablet: Page}>({
  tablet: async ({browser, page: owner}, use) => {
    await pacePasskeyFlow();
    const source = await VirtualAuthenticator.attach(owner);
    await owner.goto('/settings/security');
    const [added] = await Promise.all([
      owner.waitForResponse('**/api/me/passkeys/finish'),
      owner.getByRole('button', {name: 'Add a passkey', exact: true}).click(),
    ]);
    expect(added.ok()).toBe(true);
    const {id} = (await added.json()) as {id: string};
    expect(id).toBeTruthy();
    const device = await browser.newContext({storageState: {cookies: [], origins: []}});
    try {
      const tablet = await device.newPage();
      const authenticator = await VirtualAuthenticator.attach(tablet);
      const [key] = await source.credentials();
      if (!key) throw new Error('Expected the newly registered tablet passkey');
      await authenticator.add(key);
      await use(tablet);
    } finally {
      await device.close();
      const removed = await owner.request.delete(`/api/me/passkeys/${id}`, {headers: {Origin: env.publicUrl}});
      expect(removed.ok()).toBe(true);
    }
  },
});

interface DownloadSummary {
  id: string;
  name: string;
  kind: string;
  state: string;
  source: string;
  item_ids: string[];
}

async function downloadsNamed(page: Page, name: string): Promise<DownloadSummary[]> {
  const body = (await (await page.request.get('/api/downloads?state=all')).json()) as {items: DownloadSummary[]};
  return body.items.filter(download => download.name === name);
}

/** Completed uploads keep their original filename one level below the library. */
function sharedFiles(library: string, name: string): string[] {
  return readdirSync(stashPath(library), {withFileTypes: true})
    .filter(entry => entry.isDirectory())
    .map(entry => `${library}/${entry.name}/${name}`)
    .filter(exists);
}

async function expectSortedShare(page: Page, name: string, metadata: {title: string; year: number} | {taken_local: string}, timeout = 30_000) {
  const photo = 'taken_local' in metadata;
  const library = photo ? 'Photos' : 'Movies';
  await expect.poll(() => downloadsNamed(page, name), {timeout}).toMatchObject([
    {kind: 'upload', state: 'sorted', item_ids: [expect.any(String)]},
  ]);
  const [download] = await downloadsNamed(page, name);
  if (!download) throw new Error(`Sorted upload disappeared: ${name}`);
  const item = await apiJson<{rel_path: string}>(page.request, `/api/items/${download.item_ids[0]}`);
  expect(item).toMatchObject({
    source_download_id: download.id, library_id: photo ? LIBRARY.photos : LIBRARY.movies,
    category: photo ? 'photo' : 'movie', ...metadata,
  });
  expect(sharedFiles(library, name)).toEqual([item.rel_path]);
}

test('the manifest offers PopcornStash for photos, videos and other files as well as links', async ({request}) => {
  const response = await request.get('/manifest.webmanifest');
  expect(response.status()).toBe(200);
  const manifest = await response.json();
  expect(manifest.share_target).toEqual({
    action: '/share',
    method: 'POST',
    enctype: 'multipart/form-data',
    params: {
      title: 'title',
      text: 'text',
      url: 'url',
      files: [{name: 'files', accept: ['image/*', 'video/*', 'audio/*', 'application/pdf', '*/*']}],
    },
  });
});

test('a photo and a video shared from another app upload through Downloads and are sorted', async ({page}) => {
  const videoName = 'Juniper.Hollow.2015.720p.WEB.mp4';
  const photoName = 'IMG_20240612_101500.jpg';
  const video = makeClip(videoName);
  const photo = makePhoto(photoName);

  await withServiceWorker(page);
  const landed = await postShare(page, {
    fields: {title: 'Holiday'},
    files: [
      {path: video, type: 'video/mp4'},
      {path: photo, type: 'image/jpeg'},
    ],
  });
  // The service worker answered: the server itself only serves the share page on GET.
  expect(landed.redirected, `the share was answered with ${landed.status} at ${landed.url}`).toBe(true);
  const target = new URL(landed.url);
  expect(target.pathname).toBe('/share');
  expect(target.searchParams.get('files')).toMatch(/^[0-9a-f-]{36}$/);
  // Both files (and the note listing them) are kept on the device until the person decides.
  expect(await storedShareKeys(page)).toHaveLength(3);

  await page.goto(landed.url);
  await expect(page.getByRole('heading', {level: 1, name: 'Add shared files'})).toBeVisible();
  const list = page.getByRole('list', {name: 'Shared files'});
  await expect(list.getByRole('listitem')).toHaveCount(2);
  await expect(list.getByRole('listitem').filter({hasText: videoName})).toContainText('Video');
  await expect(list.getByRole('listitem').filter({hasText: photoName})).toContainText('Photo');
  // Nothing is uploaded before the person confirms.
  expect(await downloadsNamed(page, videoName)).toEqual([]);

  await page.getByRole('button', {name: 'Upload to Downloads'}).click();
  await expect(page).toHaveURL(/\/downloads$/);

  // Both pass through Downloads/Completed and are sorted into the library.
  await expectSortedShare(page, videoName, {title: 'Juniper Hollow', year: 2015});
  await expectSortedShare(page, photoName, {taken_local: '2024-06-12T10:15:00'});
  await expect.poll(() => sortedFromCompleted(videoName)).toBe(true);
  await expect.poll(() => sortedFromCompleted(photoName)).toBe(true);

  // The copies kept on the device are deleted once the uploads are done.
  await expect.poll(() => storedShareKeys(page), {timeout: 15_000}).toEqual([]);
  await page.goto(landed.url);
  await expect(page.getByRole('heading', {name: 'Nothing left to upload'})).toBeVisible();
});

test('cancelling a share deletes the kept files and uploads nothing', async ({page}) => {
  const name = 'IMG_20230102_090000.jpg';
  const photo = makePhoto(name);
  await withServiceWorker(page);
  const landed = await postShare(page, {files: [{path: photo, type: 'image/jpeg'}]});
  expect(landed.redirected).toBe(true);
  await page.goto(landed.url);
  await expect(page.getByRole('heading', {level: 1, name: 'Add shared files'})).toBeVisible();
  await expect(page.getByRole('list', {name: 'Shared files'}).getByRole('listitem')).toHaveCount(1);

  await page.getByRole('button', {name: 'Cancel'}).click();
  await expect(page).toHaveURL(/\/$/);
  await expect.poll(() => storedShareKeys(page)).toEqual([]);
  expect(await downloadsNamed(page, name)).toEqual([]);
});

tabletTest('files shared while signed out wait for sign-in, then upload', async ({tablet: page}) => {
  const name = 'Marble.Stairs.2012.720p.WEB.mp4';
  const clip = makeClip(name, 3, 90);

  await withServiceWorker(page, '/login');
  const landed = await postShare(page, {files: [{path: clip, type: 'video/mp4'}]});
  expect(landed.redirected).toBe(true);
  await page.goto(landed.url);
  await expect(page).toHaveURL(/\/login\?next=%2Fshare%3Ffiles%3D/);
  // Nothing is lost while the person signs in.
  expect(await storedShareKeys(page)).toHaveLength(2);

  await page.getByRole('button', {name: 'Sign in with a passkey'}).click();
  await expect(page).toHaveURL(landed.url);
  const files = page.getByRole('list', {name: 'Shared files'}).getByRole('listitem');
  await expect(files).toHaveCount(1);
  await expect(files).toContainText(name);
  await page.getByRole('button', {name: 'Upload to Downloads'}).click();
  await expect(page).toHaveURL(/\/downloads$/);
  await expectSortedShare(page, name, {title: 'Marble Stairs', year: 2012});
  await expect.poll(() => storedShareKeys(page), {timeout: 15_000}).toEqual([]);
});

const chunkUrl = /\/api\/uploads\/[^/]+\?offset=\d+$/;

test('a shared upload cut off by a reload continues from the copy kept on the device', async ({page}) => {
  const name = 'Lamp.Market.2010.720p.WEB.mp4';
  const clip = makeClip(name, 3, 320);
  // Hold the first chunk across reload, then release only its retry.
  const chunks: Request[] = [];
  let releaseRetry!: () => void;
  const ready = new Promise<void>(resolve => { releaseRetry = resolve; });
  await page.route(chunkUrl, async route => {
    const request = route.request();
    chunks.push(request);
    if (chunks.length === 1) {
      // Interrupt the PUT at the leave prompt, while this handler still owns it.
      const dialog = await page.waitForEvent('dialog');
      await route.abort('aborted');
      await dialog.accept();
      return;
    }
    await ready;
    await route.continue();
  });
  await withServiceWorker(page);
  const landed = await postShare(page, {files: [{path: clip, type: 'video/mp4'}]});
  await page.goto(landed.url);
  await page.getByRole('button', {name: 'Upload to Downloads'}).click();
  await expect(page).toHaveURL(/\/downloads$/);
  const progress = page.getByRole('progressbar', {name: `${name} progress`, exact: true});
  const upload = page.getByRole('list', {name: 'In progress', exact: true}).getByRole('listitem').filter({has: progress});
  await expect(progress).toBeVisible();
  await expect(upload.getByText('Uploading', {exact: true})).toBeVisible();
  await expect.poll(() => chunks.length).toBe(1);

  await page.reload();
  // The upload carries on by itself: nobody has to choose the file again.
  await expect.poll(() => chunks.length).toBe(2);
  const [original, retry] = chunks;
  if (!original || !retry) throw new Error('Expected the interrupted chunk and its retry');
  await expect.poll(() => original.failure()).not.toBeNull();
  expect(retry.url()).toBe(original.url());
  await expect(progress).toBeVisible();
  await expect(upload.getByText('Uploading', {exact: true})).toBeVisible();
  releaseRetry();
  await expectSortedShare(page, name, {title: 'Lamp Market', year: 2010}, 40_000);
  await expect.poll(() => storedShareKeys(page), {timeout: 15_000}).toEqual([]);
});

test('a link shared from another app still opens the link flow', async ({page, baseURL}) => {
  const shared = 'https://203.0.113.10/e2e/shared-link.mp4';
  await withServiceWorker(page);
  await submitShareForm(page, {title: 'Beach day', text: `Look at this ${shared}`, url: ''});
  await expect(page).toHaveURL(/\/share\?title=Beach/);
  await expect(page.getByRole('heading', {level: 1, name: 'Add shared link'})).toBeVisible();
  await expect(page.getByText(shared)).toBeVisible();
  // Nothing is kept on the device for a link.
  expect(await storedShareKeys(page)).toEqual([]);

  await page.getByRole('button', {name: 'Add to Downloads'}).click();
  await expect(page.getByRole('heading', {level: 1, name: 'Added to Downloads'})).toBeVisible();
  const added = (await page.request.get('/api/downloads?state=all').then(response => response.json())).items.find(
    (download: DownloadSummary) => download.source === shared,
  ) as DownloadSummary;
  expect(added).toMatchObject({kind: 'http', name: 'shared-link.mp4'});
  // 203.0.113.0/24 never answers; remove the download again.
  expect((await page.request.delete(`/api/downloads/${added.id}`, {headers: {Origin: baseURL ?? ''}})).status()).toBe(204);
});

test('Settings and the share page explain how to share from an Android phone', async ({page}) => {
  await page.goto('/settings/devices');
  // The Android app leads: what it does, where to get it, and how it signs in or pairs here.
  const app = page.getByRole('region', {name: 'Android app'});
  await expect(app).toContainText('links, photos and videos');
  await expect(app).toContainText('not in a store');
  await expect(app.getByRole('link', {name: /How to build and install it/})).toHaveAttribute(
    'href',
    /docs\/android\.md$/,
  );
  // Pairing works on every server, so it comes first; the passkey only once the server is set up for it.
  const steps = app.getByRole('list', {name: 'How to connect the Android app'}).getByRole('listitem');
  await expect(steps.last()).toContainText(/^Choose Pair with a code/);
  await expect(steps.last()).toContainText('Once you set the server up for it, you can sign in with your passkey');
  await expect(steps.last().getByRole('link', {name: /How to set it up/})).toHaveAttribute(
    'href',
    /docs\/android\.md#sign-in-with-a-passkey$/,
  );
  // Without the app, installing the web app from Chrome still adds PopcornStash to the share sheet.
  const web = page.getByRole('region', {name: 'Share without the app'});
  await expect(web).toContainText('Install app');
  await expect(web).toContainText('Add to Home screen');
  await expect(web).toContainText('Share, then PopcornStash');
  // In that order: the app, the Chrome extension, then the way without the app.
  const top = async (name: string) => (await page.getByRole('region', {name}).boundingBox())?.y ?? -1;
  const appTop = await top('Android app');
  const extensionTop = await top('Chrome extension');
  expect(appTop).toBeGreaterThan(0);
  expect(appTop).toBeLessThan(extensionTop);
  expect(extensionTop).toBeLessThan(await top('Share without the app'));
  // Every group heading sits on one line in the intro column.
  for (const heading of await page.locator('section[aria-labelledby] h3').all()) {
    const box = await heading.boundingBox();
    const lineHeight = await heading.evaluate(element => parseFloat(getComputedStyle(element).lineHeight));
    expect(box?.height ?? 0, (await heading.textContent()) ?? '').toBeLessThan(lineHeight * 1.5);
  }

  // Opened with nothing shared, the share page says the same.
  await page.goto('/share');
  const note = page.getByRole('region', {name: 'On Android'});
  await expect(note).toContainText('Android app');
  await expect(note).toContainText('Install app');
  await expect(note).toContainText('links, photos and videos');
});

const UPLOADS_KEY = 'popcornstash.uploads.v1';

/** Interrupted uploads the web app remembers on this device (web/src/components/uploads/uploadQueue.ts). */
async function rememberedUploads(page: Page): Promise<{uploadId: string; name: string}[]> {
  const raw = await page.evaluate(key => localStorage.getItem(key), UPLOADS_KEY);
  return raw ? (JSON.parse(raw) as {uploadId: string; name: string}[]) : [];
}

/** An invite link for a new family member, made by the owner on the owner's own device. */
async function memberInvite(page: Page): Promise<string> {
  await page.goto('/settings/people');
  await page.getByRole('button', {name: 'Invite someone'}).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', {name: 'Create invite link'}).click();
  await expect(dialog.getByText('Send this link')).toBeVisible();
  const link = (await dialog.locator('output').textContent())?.trim() ?? '';
  expect(link).toMatch(/\/invite\//);
  return link;
}

/**
 * One family tablet: the owner signs in on it, shares a clip from another app
 * and starts its upload, which is held mid-way.
 */
async function ownerSharesOnTablet(
  page: Page,
  name: string,
  hue: number,
): Promise<{uploadId: string; shareUrl: string}> {
  const clip = makeClip(name, 3, hue);
  await withServiceWorker(page, '/login');
  await page.getByRole('button', {name: 'Sign in with a passkey'}).click();
  await expect(page).toHaveURL(/\/$/);
  expect(await apiJson(page.request, '/api/me')).toMatchObject({role: 'owner'});

  // Hold only the owner's first PUT until the session ends.
  await page.route(chunkUrl, async route => {
    await page.waitForURL(/\/login/);
    await route.abort('aborted');
  }, {times: 1});
  page.on('dialog', dialog => void dialog.accept());
  const landed = await postShare(page, {files: [{path: clip, type: 'video/mp4'}]});
  await page.goto(landed.url);
  const [chunk] = await Promise.all([
    page.waitForRequest(chunkUrl),
    page.getByRole('button', {name: 'Upload to Downloads'}).click(),
  ]);
  await expect(page).toHaveURL(/\/downloads$/);
  await expect(page.getByRole('progressbar', {name: `${name} progress`})).toBeVisible();
  await expect.poll(async () => (await rememberedUploads(page)).map(record => record.name)).toContain(name);
  const uploadId = (await rememberedUploads(page)).find(record => record.name === name)?.uploadId;
  if (!uploadId) throw new Error('Expected a remembered shared upload');
  expect(new URL(chunk.url()).pathname).toBe(`/api/uploads/${uploadId}`);
  expect(await storedShareKeys(page)).toHaveLength(2);
  return {uploadId, shareUrl: landed.url};
}

/** A family member joins on the tablet with the invite, then opens Downloads. */
async function memberJoinsAndOpensDownloads(page: Page, link: string, displayName: string): Promise<void> {
  // Catch even failed resume attempts during sign-in and on both page loads.
  const uploads = /\/api\/uploads(?:\/|$)/;
  const attempts: string[] = [];
  page.on('request', request => {
    if (uploads.test(request.url())) attempts.push(request.method());
  });
  await page.goto(link);
  await page.getByLabel('Your name').fill(displayName);
  await page.getByRole('button', {name: 'Create passkey and join'}).click();
  await expect(page).toHaveURL(/\/$/);
  expect(await (await page.request.get('/api/me')).json()).toMatchObject({role: 'member'});
  await page.goto('/downloads');
  await expect(page.getByRole('heading', {level: 1, name: 'Downloads'})).toBeVisible();
  expect(attempts).toEqual([]);
  await expect(page.waitForRequest(uploads, {timeout: 8_000})).rejects.toThrow(errors.TimeoutError);
}

/** Check the UI, download history and both file layouts for leaked uploads. */
async function expectNothingUploaded(page: Page, name: string, sorted: string): Promise<void> {
  await expect(page.getByRole('progressbar', {name: `${name} progress`})).toHaveCount(0);
  expect(await downloadsNamed(page, name)).toEqual([]);
  expect(exists(sorted)).toBe(false);
  expect(sharedFiles('Movies', name)).toEqual([]);
}

tabletTest('signing out stops shared uploads and deletes the kept files, so the next person gets none of them', async ({
  page: owner,
  baseURL,
  tablet: page,
}) => {
  const link = await memberInvite(owner);
  const name = 'Quiet.Orchard.2009.720p.WEB.mp4';
  const {uploadId} = await ownerSharesOnTablet(page, name, 140);

  await page.getByRole('button', {name: 'Sign out'}).click();
  await expect(page).toHaveURL(/\/login/);
  // Nothing of the owner's is left on the device, and the partial upload is gone from the server.
  await expect.poll(() => storedShareKeys(page)).toEqual([]);
  expect(await rememberedUploads(page)).toEqual([]);
  const status = await owner.request.get(`/api/uploads/${uploadId}`, {headers: {Origin: baseURL ?? ''}});
  expect(await status.json()).toMatchObject({state: 'cancelled'});

  await memberJoinsAndOpensDownloads(page, link, 'Alex Example');
  await expectNothingUploaded(page, name, 'Movies/Quiet Orchard (2009)/Quiet Orchard (2009).mp4');
});

tabletTest('an upload cut off when the session ends never continues under the next person on the device', async ({
  page: owner,
  baseURL,
  tablet: page,
}) => {
  const link = await memberInvite(owner);
  const name = 'Paper.Lantern.2013.720p.WEB.mp4';
  const {shareUrl} = await ownerSharesOnTablet(page, name, 260);

  // The session ends without the Sign out button (it expired, or was ended elsewhere).
  expect((await page.request.post('/api/auth/logout', {data: {}, headers: {Origin: baseURL ?? ''}})).status()).toBe(204);
  await page.goto('/login');
  await expect(page.getByRole('button', {name: 'Sign in with a passkey'})).toBeVisible();

  // Someone else signs in on the same device: the owner's upload does not continue as theirs.
  await memberJoinsAndOpensDownloads(page, link, 'Jo Example');
  await expectNothingUploaded(page, name, 'Movies/Paper Lantern (2013)/Paper Lantern (2013).mp4');
  // Reopening the original share URL must not expose the previous person's files.
  await page.goto(shareUrl);
  await expect(page.getByRole('heading', {name: 'Nothing left to upload'})).toBeVisible();
  await expect(page.getByRole('button', {name: 'Upload to Downloads'})).toHaveCount(0);
  await expect(page.getByText(name, {exact: true})).toHaveCount(0);
  // It stays the owner's: still remembered on the device for them, and still kept.
  expect((await rememberedUploads(page)).map(record => record.name)).toContain(name);
  expect(await storedShareKeys(page)).toHaveLength(2);
});
