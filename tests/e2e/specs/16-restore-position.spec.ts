import {expect, test, type Locator, type Page} from '@playwright/test';
import {env, LIBRARY, libraryPath} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState), viewport: {width: 390, height: 640}, contextOptions: {reducedMotion: 'reduce'}});

const items = Array.from({length: 80}, (_, index) => ({
  id: `sample-${index}`, title: `Sample ${index}`, rel_path: `sample-${index}.txt`,
  kind: 'other', category: 'other', status: 'ready', place: 'library', library_id: LIBRARY.movies,
  size: 100, added_at: 1, thumb: null, progress: null, favorite: false, media: null,
}));

test.beforeEach(async ({page}) => {
  await page.route('**/api/items/sample-*', route => {
    const id = new URL(route.request().url()).pathname.split('/').pop();
    return route.fulfill({json: items.find(item => item.id === id)});
  });
});

async function openTile(page: Page, tile: Locator) {
  await tile.evaluate(link => link.scrollIntoView({block: 'center', inline: 'start', behavior: 'instant'}));
  await expect(tile).toBeInViewport();
  const position = await tile.evaluate(link => {
    const {top, left} = link.getBoundingClientRect();
    return {top: Math.round(top), left: Math.round(left), scroll: window.scrollY};
  });
  expect(position.scroll).toBeGreaterThan(0);
  await tile.click();
  await expect(page.getByRole('heading', {level: 1, name: /^Sample /})).toBeVisible();
  await expect.poll(() => page.evaluate(() => window.scrollY)).toBe(0);
  return position;
}

test('Back retraces paged search results, but a fresh Search starts at the top', async ({page}) => {
  await page.route(url => url.pathname === '/api/items', route => {
    const more = new URL(route.request().url()).searchParams.has('cursor');
    return route.fulfill({json: {items: more ? items.slice(60) : items.slice(0, 60), next_cursor: more ? null : 'more'}});
  });
  await page.goto('/search?q=Sample');
  await page.locator('a[href="/item/sample-59"]').scrollIntoViewIfNeeded();
  const tile = page.locator('a[href="/item/sample-72"]');
  const before = await openTile(page, tile);
  await page.goBack();
  await expect(tile).toBeFocused();
  expect(await page.evaluate(() => window.scrollY)).toBe(before.scroll);
  await openTile(page, tile);
  await page.getByRole('navigation', {name: 'Quick links'}).getByRole('link', {name: 'Search'}).click();
  await expect(page.locator('a[href="/item/sample-0"]')).toBeInViewport();
  expect(await page.evaluate(() => window.scrollY)).toBe(0);
});

test('Back yields to keyboard input while results reload', async ({page}) => {
  let release!: () => void;
  const hold = new Promise<void>(resolve => { release = resolve; });
  let returning = false;
  await page.route(url => url.pathname === '/api/items', async route => {
    if (returning) await hold;
    await route.fulfill({json: {items: items.slice(0, 40), next_cursor: null}});
  });
  await page.goto('/search');
  const tile = page.locator('a[href="/item/sample-30"]');
  await openTile(page, tile);
  returning = true;
  const field = page.getByRole('textbox', {name: 'Search titles and filenames'});
  try {
    await page.goBack();
    await expect(page.getByRole('status', {name: 'Loading', exact: true})).toBeVisible();
    await field.press('Home');
  } finally { release(); }
  await expect(tile).toBeAttached();
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))));
  await expect(field).toBeFocused();
  await expect(tile).not.toBeInViewport();
});

for (const [name, path] of [['Home', '/'], ['library', libraryPath(LIBRARY.movies)]] as const) {
  test(`Back restores the same ${name} shelf and tile on both axes`, async ({page}) => {
    const shelf = items.slice(0, 8);
    const feed = {continue_watching: shelf, suggested: shelf, recent: shelf, collections: [], next_cursor: null};
    const library = {id: LIBRARY.movies, name: 'Samples', icon: 'film', layout: 'posters', item_count: 8, content_type: 'video', claims: []};
    await page.route('**/api/libraries', route => route.fulfill({json: {libraries: [library]}}));
    await page.route(`**/api${libraryPath(library.id)}`, route => route.fulfill({json: library}));
    await page.route(`**/api${libraryPath(library.id)}/feed`, route => route.fulfill({json: feed}));
    await page.route('**/api/home', route => route.fulfill({json: {
      ...feed, libraries: [{library, recent: shelf, shows: []}], inbox_count: 0, other_files_count: 0,
    }}));
    await page.goto(path);
    const tile = page.getByRole('list', {name: 'Suggested for you'}).locator('a[href="/item/sample-5"]');
    const before = await openTile(page, tile);
    await page.goBack();
    await expect(tile).toBeFocused();
    await expect(tile).toBeInViewport();
    expect(await tile.evaluate(link => Math.round(link.getBoundingClientRect().left))).toBe(before.left);
    expect(await tile.evaluate(link => Math.round(link.getBoundingClientRect().top))).toBe(before.top);
  });
}
