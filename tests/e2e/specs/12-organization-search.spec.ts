/** Real folders, bulk moves, Inbox deletion and picture gestures; isolated fixture only. */
import fs from 'node:fs';
import path from 'node:path';
import {expect, test, type Request} from '@playwright/test';
import {env, findItem, LIBRARY} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});
test.describe.configure({mode: 'serial'});

test('create a subfolder and move a searched selection without changing watch history', async ({page}) => {
  await page.goto('/');
  const tin = await findItem(page.request, 'Tin Lighthouse');
  const original = path.join(env.stash, tin.rel_path);
  const parent = path.dirname(original);
  // Both files have valid media bytes, independent of the fixture's existing titles.
  fs.copyFileSync(original, path.join(env.stash, 'Movies', 'Collection One (2020).mp4'));
  fs.copyFileSync(original, path.join(env.stash, 'Movies', 'Collection Two (2021).mp4'));
  const headers = {Origin: env.publicUrl};
  expect((await page.request.post('/api/library/rescan', {headers})).status()).toBe(202);
  await page.goto(`/libraries/${LIBRARY.movies}/folders`);
  await page.getByLabel('Search this folder and its subfolders', {exact: true}).fill('Collection');
  await expect(page.getByRole('checkbox')).toHaveCount(2);
  const result = await (await page.request.get(`/api/items?library_id=${LIBRARY.movies}&q=Collection`)).json() as {items: {id: string}[]};
  const id = result.items[0]!.id;
  expect((await page.request.put(`/api/items/${id}/progress`, {headers, data: {position_s: 20, duration_s: 45}})).status()).toBe(204);
  await page.getByLabel('New subfolder in this destination').fill('Favorites');
  await page.getByRole('button', {name: 'Create folder', exact: true}).click();
  await expect.poll(() => fs.existsSync(path.join(env.stash, 'Movies', 'Favorites'))).toBe(true);
  await expect(page.getByRole('checkbox')).toHaveCount(2);
  await page.getByRole('button', {name: 'Select shown (2)', exact: true}).click();
  // Folder appears twice: source and destination. Choose it in the destination browser.
  const folders = page.getByRole('button', {name: 'Favorites', exact: true});
  await expect(folders).toHaveCount(2);
  await folders.last().click();
  await page.getByRole('button', {name: 'Move selected (2)', exact: true}).click();
  // The first rename may be visible before the second move and database update.
  const moved = page.waitForResponse(r => r.request().method() === 'POST'
    && new URL(r.url()).pathname === `/api/libraries/${LIBRARY.movies}/move`);
  await page.getByRole('alertdialog').getByRole('button', {name: 'Move files', exact: true}).click();
  const response = await moved;
  expect(response.ok()).toBe(true);
  expect(await response.json()).toMatchObject({completed: expect.arrayContaining(result.items.map(item => item.id)), failed: []});
  for (const file of ['Collection One (2020).mp4', 'Collection Two (2021).mp4']) {
    expect(fs.existsSync(path.join(env.stash, 'Movies', 'Favorites', file))).toBe(true);
  }
  const fresh = await (await page.request.get(`/api/items/${id}`)).json() as {progress: {position_s: number}; rel_path: string};
  expect(fresh.progress.position_s).toBe(20);
  expect(fresh.rel_path).toContain('Movies/Favorites/');
  expect(fs.existsSync(parent)).toBe(true);
  await page.screenshot({path: path.join(env.work, 'folders-desktop.png'), fullPage: true});
  await page.setViewportSize({width: 390, height: 844});
  await page.screenshot({path: path.join(env.work, 'folders-phone.png'), fullPage: true});
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

test('Search navigation searches globally and inside one library', async ({page}) => {
  await page.goto('/search?q=Collection');
  await expect(page.getByRole('heading', {name: 'Search', exact: true})).toBeVisible();
  await expect(page.getByRole('link', {name: /Collection One/})).toBeVisible();
  // A scope change must hide global results even before the library answers.
  let releaseSearch!: () => void;
  const held = new Promise<void>(resolve => { releaseSearch = resolve; });
  await page.route(url => url.pathname === '/api/items' && url.searchParams.get('library_id') === LIBRARY.photos, async route => {
    await held;
    await route.continue();
  }, {times: 1});
  const scope = page.getByRole('combobox', {name: 'Search in', exact: true});
  await expect(scope).toContainText('All libraries and Inbox');
  try {
    await scope.click();
    await page.getByRole('option', {name: 'Photos', exact: true}).click();
    await expect(page.getByRole('status', {name: 'Loading', exact: true})).toBeVisible();
    await expect(page.getByRole('link', {name: /Collection One/})).toHaveCount(0);
    await expect(page.getByRole('textbox', {name: 'Search titles and filenames'})).toHaveValue('Collection');
  } finally { releaseSearch(); }
  await expect(page.getByText('No files match “Collection”', {exact: true})).toBeVisible();
  await expect(page.getByText('Try another library or search for part of the name.')).toBeVisible();
  await expect(page.getByRole('button', {name: 'Turn off Favourites'})).toHaveCount(0);
  await expect(scope).toContainText('Photos');
  await page.goto(`/search?library=${LIBRARY.photos}&q=Collection`);
  await expect(page.getByText('No files match “Collection”', {exact: true})).toBeVisible();
  await page.goto(`/search?library=${LIBRARY.movies}&q=Collection`);
  await expect(page.getByRole('link', {name: /Collection Two/})).toBeVisible();
});

test.describe('compact Search', () => {
  test.use({hasTouch: true, isMobile: true});

  test('both recovery actions stay reachable when library, sort and query text wrap', async ({page}) => {
    await page.route(url => url.pathname === '/api/items', route => route.fulfill({json: {items: [], next_cursor: null}}));
    const dock = page.getByRole('navigation', {name: 'Quick links'});
    const favourites = page.getByRole('button', {name: 'Favourites', exact: true});
    const turnOff = page.getByRole('button', {name: 'Turn off Favourites', exact: true});
    const clear = page.getByRole('button', {name: 'Clear search', exact: true});
    const search = 'A long name that wraps';
    for (const [width, height, scale] of [
      [320, 568, 100], [320, 568, 125], [320, 568, 150], [320, 568, 200],
      [320, 720, 100], [375, 720, 150], [412, 892, 200],
      [568, 320, 100], [568, 320, 200], [680, 380, 125], [799, 390, 200],
    ] as const) {
      await page.setViewportSize({width, height});
      await page.goto('/search?fav=1&sort=added&q=' + encodeURIComponent(search));
      await page.evaluate(percent => { document.documentElement.style.fontSize = percent + '%'; }, scale);
      await expect(turnOff).toBeVisible();
      await expect(favourites).toHaveAttribute('aria-pressed', 'true');
      await page.evaluate(() => document.fonts.ready);
      const top = (await dock.boundingBox())!.y;
      for (const action of [turnOff, clear]) {
        const box = (await action.boundingBox())!;
        expect(box.y + box.height).toBeLessThanOrEqual(top);
        expect(await action.evaluate(el => {
          const {left, top, width, height} = el.getBoundingClientRect();
          return [-23.5, 0, 23.5].every(dy => el.contains(document.elementFromPoint(left + width / 2, top + height / 2 + dy)));
        })).toBe(true);
      }
      if (scale === 200 || height < 440) {
        const status = page.getByText('0 results', {exact: true});
        const scope = page.getByRole('combobox', {name: 'Search in'});
        await expect(status).toBeVisible();
        expect((await status.boundingBox())!.y).toBeLessThan((await scope.boundingBox())!.y);
        await expect(scope).toHaveText('All + Inbox', {useInnerText: true});
        expect(await scope.evaluate(el => [...el.children].every(node => node.scrollWidth <= node.clientWidth))).toBe(true);
        await scope.tap();
        await expect(page.getByRole('option', {name: 'All libraries and Inbox'})).toBeVisible();
        await page.keyboard.press('Escape');
        await expect(page.getByRole('dialog')).toHaveCount(0);
      }
      if (height < 440) {
        await page.getByRole('combobox', {name: 'Sort by'}).tap();
        await expect(page.getByRole('option', {name: 'Recently added'})).toHaveAttribute('aria-selected', 'true');
        await page.keyboard.press('Escape');
        await expect(page.getByRole('dialog')).toHaveCount(0);
      }
      await turnOff.tap();
      await expect(favourites).toHaveAttribute('aria-pressed', 'false');
      await expect(page.getByRole('textbox', {name: 'Search titles and filenames'})).toHaveValue(search);
    }
  });

  test('Clear search starts above the dock and clears only the query', async ({page}) => {
    await page.route(url => url.pathname === '/api/items', route => route.fulfill({json: {items: [], next_cursor: null}}));
    const clear = page.getByRole('button', {name: 'Clear search', exact: true});
    const dock = page.getByRole('navigation', {name: 'Quick links'});
    for (const [width, height, scale] of [
      [320, 568, 100], [320, 568, 125], [320, 568, 200],
      [375, 720, 100], [375, 720, 150], [412, 892, 200],
      [568, 320, 200], [680, 380, 100], [680, 380, 125],
    ] as const) {
      await page.setViewportSize({width, height});
      await page.goto(`/search?library=${LIBRARY.movies}&q=${'Z'.repeat(40)}`);
      await page.evaluate(percent => { document.documentElement.style.fontSize = percent + '%'; }, scale);
      await expect(page.getByRole('heading', {name: 'No matching files'})).toBeVisible();
      await expect(dock).toBeVisible();
      await page.evaluate(() => document.fonts.ready);
      // Measure before focus or tap can scroll an obscured action into view.
      const box = (await clear.boundingBox())!;
      expect(box.y + box.height).toBeLessThanOrEqual((await dock.boundingBox())!.y);
      expect(await clear.evaluate(el => {
        const {left, top, width, height} = el.getBoundingClientRect();
        return [-23.5, 23.5].every(dy => el.contains(document.elementFromPoint(left + width / 2, top + height / 2 + dy)));
      })).toBe(true);
      if (scale === 100) await page.touchscreen.tap(box.x + box.width / 2, box.y + box.height / 2);
      else await clear.press('Enter');
      await expect(page.getByRole('textbox', {name: 'Search titles and filenames'})).toHaveValue('');
      expect(Object.fromEntries(new URL(page.url()).searchParams)).toEqual({library: LIBRARY.movies});
    }
  });
});

test('Search can turn off Favourites without losing the query, library or sort', async ({page}) => {
  await page.goto(`/search?library=${LIBRARY.movies}&sort=added`);
  const query = page.getByRole('textbox', {name: 'Search titles and filenames'});
  const film = page.getByRole('link', {name: /Tin Lighthouse/});
  const favourites = page.getByRole('button', {name: 'Favourites', exact: true});
  await query.fill('Lighthouse');
  await query.press('Enter');
  await expect(page).toHaveURL(/[?&]q=Lighthouse(&|$)/);
  await expect(film).toBeVisible();
  await favourites.click();
  await expect(page.getByText('This search only includes your favourites.')).toBeVisible();
  await expect(film).toHaveCount(0);
  const reset = page.getByRole('button', {name: 'Turn off Favourites', exact: true});
  const clear = page.getByRole('button', {name: 'Clear search', exact: true});
  await expect(reset).toBeVisible();
  await expect(clear).toBeVisible();
  await page.setViewportSize({width: 320, height: 720});
  await expect.poll(async () => {
    const first = await reset.boundingBox();
    const second = await clear.boundingBox();
    return first && second && second.y >= first.y + first.height;
  }).toBe(true);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await reset.click();
  await expect(film).toBeVisible();
  await expect(favourites).toHaveAttribute('aria-pressed', 'false');
  await expect(query).toHaveValue('Lighthouse');
  await expect(page.getByRole('combobox', {name: 'Search in'})).toContainText('Movies');
  await expect(page.getByRole('combobox', {name: 'Sort by'})).toContainText('Recently added');
  expect(Object.fromEntries(new URL(page.url()).searchParams)).toEqual({library: LIBRARY.movies, sort: 'added', q: 'Lighthouse'});

  await favourites.click();
  await clear.click();
  await expect(query).toHaveValue('');
  await expect(favourites).toHaveAttribute('aria-pressed', 'true');
  await expect(clear).toHaveCount(0);
});

test('bulk image deletion removes waiting and ignored files and an older read cannot restore rows', async ({page}) => {
  await page.goto('/');
  const headers = {Origin: env.publicUrl};
  expect((await page.request.put('/api/settings', {headers, data: {auto_sort: false}})).status()).toBe(200);
  for (const name of ['bulk-cover-a.jpg', 'bulk-cover-b.jpg', 'bulk-keep.txt']) {
    const file = path.join(env.stash, 'Inbox', name);
    fs.writeFileSync(file, `Synthetic fixture ${name}`);
    const old = new Date(Date.now() - 3_600_000); fs.utimesSync(file, old, old);
  }
  await page.request.post('/api/library/rescan', {headers});
  await page.goto('/inbox');
  await expect(page.getByRole('checkbox', {name: 'Select bulk-cover-a.jpg', exact: true})).toBeVisible();
  const ignored = page.getByRole('article', {name: 'bulk-cover-b.jpg', exact: true});
  await ignored.getByRole('button', {name: 'Ignore', exact: true}).click();
  await expect(page.getByRole('list', {name: 'Files waiting for a decision'}).getByRole('article', {name: 'bulk-cover-b.jpg'})).toHaveCount(0);
  await page.getByRole('combobox', {name: 'File type', exact: true}).click();
  await page.getByRole('option', {name: 'Images', exact: true}).click();
  await page.getByRole('button', {name: /^Left where they are/}).click();
  await expect(page.getByRole('list', {name: 'Ignored files'}).getByRole('article', {name: 'bulk-cover-b.jpg'})).toBeVisible();
  const matching = page.getByRole('checkbox', {name: /Select bulk-cover-/});
  await expect(matching).toHaveCount(2);
  await matching.nth(0).check(); await matching.nth(1).check();
  let releaseRead: () => void = () => {};
  let snapshot: Request | undefined;
  const held = new Promise<void>(resolve => { releaseRead = resolve; });
  await page.route('**/api/inbox', async route => {
    const response = await route.fetch();
    snapshot = route.request();
    await held;
    await route.fulfill({response});
  }, {times: 1});
  const id = await page.getByRole('article', {name: 'bulk-cover-a.jpg', exact: true}).getAttribute('data-inbox-id');
  expect(id).toBeTruthy();
  // An item event starts a background read. Hold its pre-deletion snapshot.
  expect((await page.request.patch(`/api/items/${id}`, {headers, data: {favorite: true}})).ok()).toBe(true);
  await expect.poll(() => snapshot !== undefined, {timeout: 8000}).toBe(true);
  const delivered = page.waitForEvent('requestfinished', request => request === snapshot);
  try {
    await page.getByRole('button', {name: 'Delete selected (2)', exact: true}).click();
    await page.getByRole('alertdialog').getByRole('button', {name: 'Move to Trash', exact: true}).click();
    await expect(matching).toHaveCount(0);
  } finally { releaseRead(); }
  await delivered;
  await expect(matching).toHaveCount(0);
  await page.getByRole('combobox', {name: 'File type', exact: true}).click();
  await page.getByRole('option', {name: 'Every file type', exact: true}).click();
  await expect(page.getByRole('checkbox', {name: 'Select bulk-keep.txt', exact: true})).toBeVisible();
  await expect(matching).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('checkbox', {name: 'Select bulk-keep.txt', exact: true})).toBeVisible();
  await expect(page.getByRole('checkbox', {name: /Select bulk-cover-/})).toHaveCount(0);
  expect(fs.existsSync(path.join(env.stash, 'Inbox', 'bulk-keep.txt'))).toBe(true);
  await page.request.post('/api/library/rescan', {headers});
  const inbox = await (await page.request.get('/api/inbox')).json() as {items: {title: string}[]; ignored: {title: string}[]};
  expect([...inbox.items, ...inbox.ignored].some(i => i.title.startsWith('bulk-cover-'))).toBe(false);
});

test('picture double taps seek fifteen seconds and clamp at media boundaries', async ({page}) => {
  const tin = await findItem(page.request, 'Tin Lighthouse');
  await page.goto(`/item/${tin.id}`);
  await page.getByRole('button', {name: /^(Play|Resume from)/}).first().click();
  const video = page.locator('video');
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBeGreaterThan(.2);
  await video.evaluate((v: HTMLVideoElement) => { v.pause(); v.currentTime = 20; });
  const rect = (await video.boundingBox())!;
  await video.dblclick({position: {x: rect.width * .1, y: rect.height * .4}});
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBeCloseTo(5, 0);
  await video.dblclick({position: {x: rect.width * .9, y: rect.height * .4}});
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBeCloseTo(20, 0);
  await video.evaluate((v: HTMLVideoElement) => { v.currentTime = 2; });
  await page.getByRole('button', {name: 'Back 15 seconds', exact: true}).click();
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBe(0);
  await video.evaluate((v: HTMLVideoElement) => { v.currentTime = 40; });
  await video.dblclick({position: {x: rect.width * .9, y: rect.height * .4}});
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => Math.abs(v.currentTime - v.duration))).toBeLessThan(.2);
});
