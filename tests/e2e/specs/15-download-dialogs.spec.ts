import {expect, test, type Page} from '@playwright/test';
import {env} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

const download = {
  id: 'dialog-fixture', kind: 'torrent', name: 'Dialog fixture', source: '', state: 'paused', error: 'Ready to choose files.',
  progress: 0, total_bytes: 200, done_bytes: 0, down_bps: 0, up_bps: 0, peers: 0, eta_s: null,
  created_at: 1, completed_at: null, item_ids: [], destinations: [],
};
const endpoint = `/api/downloads/${download.id}`;

test.beforeEach(async ({page}) => {
  await page.route(url => url.pathname === '/api/downloads', route => route.fulfill({json: {items: [download]}}));
});

test.describe('mobile viewport', () => {
  test.use({hasTouch: true, isMobile: true});

  test('short screens and enlarged text keep Add and Group clear of the phone dock', async ({page}) => {
    const add = page.getByRole('button', {name: 'Add', exact: true});
    const group = page.getByRole('button', {name: 'Group by library'});
    const dock = page.getByRole('navigation', {name: 'Quick links'});
    // The configured state has one status line. Setup hints in the unconfigured
    // state legitimately place Group below the first viewport.
    await page.route('**/api/vpn/status', route => route.fulfill({json: {
      configured: true, reachable: true, state: 'connected', protected: true,
      protocol: 'wireguard', provider: 'wireguard', kill_switch: true, torrents_off: false,
    }}));
    for (const [width, height, scale] of [[320, 568, 100], [320, 568, 200], [375, 720, 150], [680, 380, 125]] as const) {
      await page.setViewportSize({width, height});
      await page.goto('/downloads');
      await page.evaluate(percent => {
        document.documentElement.style.fontSize = percent + '%';
        return document.fonts.ready.then(() => {});
      }, scale);
      await expect(group).toBeVisible();
      await expect(dock).toBeVisible();
      await expect.poll(() => add.evaluate(el => {
        const button = el.getBoundingClientRect();
        const bar = document.querySelector('[data-kozu-dock]')!.getBoundingClientRect();
        const x = button.left + button.width / 2;
        const y = button.top + button.height / 2;
        return [-23.5, 23.5].every(offset => el.contains(document.elementFromPoint(x, y + offset))) &&
          button.bottom <= bar.top;
      })).toBe(true);
      if (scale === 100 || width === 375) {
        await expect.poll(() => group.evaluate(el =>
          el.getBoundingClientRect().bottom <= document.querySelector('[data-kozu-dock]')!.getBoundingClientRect().top,
        )).toBe(true);
      }
      await add.focus();
      for (let i = 0; i < 5; i++) {
        await page.keyboard.press('Tab');
        const element = page.locator(':focus');
        await expect.poll(() => element.evaluate(el => {
          const r = el.getBoundingClientRect();
          const hit = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2);
          return el.contains(hit);
        })).toBe(true);
        if (await group.evaluate(el => el === document.activeElement)) break;
      }
      await expect(group).toBeFocused();
      await page.keyboard.press('Space');
      await expect(group).toHaveAttribute('aria-pressed', 'true');
      await expect(page).toHaveURL(/group=library/);
    }
  });
});

test('forced colors distinguish watched progress from its track in both schemes', async ({page}) => {
  const library = {id: 'samples', name: 'Samples', icon: 'film', layout: 'frames', item_count: 1, content_type: 'video', claims: []};
  const item = {
    id: 'sample', title: 'Sample clip', rel_path: 'sample.mp4', kind: 'video', category: 'movie', thumb: null,
    progress: {position_s: 30, duration_s: 120, finished: false},
  };
  await page.route('**/api/home', route => route.fulfill({json: {
    continue_watching: [item], suggested: [], libraries: [{library, recent: [], shows: []}], inbox_count: 0, other_files_count: 0,
  }}));
  await page.goto('/');
  const progress = page.getByRole('link', {name: /^Resume Sample clip/}).locator('[data-watched-progress]');
  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({forcedColors: 'active', colorScheme});
    expect(await page.evaluate(() => matchMedia('(forced-colors: active)').matches)).toBe(true);
    await expect(progress).toBeInViewport();
    const {track, fill, fraction} = await progress.evaluate(el => {
      const bar = el.firstElementChild!;
      return {
        track: getComputedStyle(el).backgroundColor, fill: getComputedStyle(bar).backgroundColor,
        fraction: bar.getBoundingClientRect().width / el.getBoundingClientRect().width,
      };
    });
    expect(fill).not.toBe(track);
    expect(fraction).toBeCloseTo(0.25);
  }
});

test('Back clears file deletion consent for the same download', async ({page}) => {
  const deletions: (string | null)[] = [];
  await page.route(url => url.pathname === endpoint, route => {
    deletions.push(new URL(route.request().url()).searchParams.get('delete_files'));
    return route.fulfill({status: 204});
  });
  // Navigate within the app so Back has a previous router entry.
  await page.goto('/search');
  await page.getByRole('navigation', {name: 'Main navigation'}).getByRole('link', {name: 'Downloads'}).click();
  const openRemove = async () => {
    await page.getByRole('button', {name: `More for ${download.name}`}).click();
    await page.getByRole('menuitem', {name: 'Remove…'}).click();
  };
  const dialog = page.getByRole('dialog', {name: 'Remove this download?'});
  const consent = dialog.getByRole('checkbox', {name: 'Also delete the downloaded files'});
  await openRemove();
  await consent.check();
  await expect(dialog.getByRole('button', {name: 'Remove and delete files'})).toBeVisible();
  await page.goBack();
  await expect(dialog).toBeHidden();
  await expect(page).toHaveURL(/\/downloads$/);
  await openRemove();
  await expect(consent).not.toBeChecked();
  await dialog.getByRole('button', {name: 'Remove', exact: true}).click();
  await expect.poll(() => deletions).toEqual(['false']);
});

test('Filter with no types clears all files and allows a manual start', async ({page}) => {
  const files = ['first.mp4', 'second.mp4'].map((path, index) => ({index, path, kind: 'video', size: 100, selected: true}));
  const starts: unknown[] = [];
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: {ready: true, review_required: true, files}}));
  await page.route(`**${endpoint}/start`, route => {
    starts.push(route.request().postDataJSON());
    return route.fulfill({json: {...download, state: 'downloading', error: null}});
  });
  await page.goto('/downloads');
  await page.getByRole('button', {name: `Review files for ${download.name}`}).click();
  const dialog = page.getByRole('dialog', {name: 'Review torrent'});
  const list = dialog.getByRole('list', {name: 'Torrent files'});
  const start = dialog.getByRole('button', {name: 'Start download'});
  await dialog.getByRole('checkbox', {name: 'Videos'}).uncheck();
  await dialog.getByRole('checkbox', {name: 'Subtitles'}).uncheck();
  await expect(list.getByRole('checkbox', {checked: true})).toHaveCount(2);
  await expect(dialog.getByText(/Filter will clear all choices/)).toBeVisible();
  for (const name of ['Minimum size', 'Maximum size']) {
    await expect(dialog.getByRole('textbox', {name})).toHaveAttribute('inputmode', 'decimal');
  }
  await expect(start).toBeDisabled();
  await dialog.getByRole('button', {name: 'Filter', exact: true}).click();
  await expect(list.getByRole('checkbox', {checked: false})).toHaveCount(2);
  await expect(start).toBeDisabled();
  await list.getByRole('checkbox', {name: 'second.mp4'}).check();
  await expect(start).toBeEnabled();
  await start.click();
  await expect.poll(() => starts).toEqual([{indices: [1], expected_selected: [0, 1]}]);
});

function manifest(review: boolean, selected = true) {
  const files = ['first.mp4', 'second.mp4'].map((path, index) => ({
    path, index, kind: 'video', size: 100, selected, complete: false, verified_bytes: 10,
  }));
  return {ready: true, review_required: review, files};
}

async function openFiles(page: Page) {
  await page.goto('/downloads');
  await page.getByRole('button', {name: `Review files for ${download.name}`}).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('list', {name: 'Torrent files'})).toBeVisible();
  return dialog;
}

test.describe('localized file sizes', () => {
  test.use({locale: 'de-DE', viewport: {width: 320, height: 568}});

  test('file rows keep the decimal quantity and unit together at 200%', async ({page}) => {
    const current = manifest(true);
    current.files[0] = {...current.files[0]!, size: 15_700_000, verified_bytes: 0};
    await page.route(`**${endpoint}/files`, route => route.fulfill({json: current}));
    const dialog = await openFiles(page);
    await page.evaluate(async () => {
      document.documentElement.style.fontSize = '200%';
      await document.fonts.ready;
    });
    await dialog.getByRole('button', {name: 'View files'}).click();
    const description = dialog.getByText(/Selected\s+15,7\sMB/);
    await expect(description).toBeInViewport({ratio: 0.99});
    await expect(description).not.toContainText('·');
    expect(await description.evaluate(el => {
      const range = document.createRange();
      range.selectNodeContents(el);
      range.setStart(el.firstChild!, el.textContent!.indexOf('15,7'));
      return range.getClientRects().length;
    })).toBe(1);
  });
});

test('the 320px review total keeps the quantity and unit on one line', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const current = manifest(true);
  current.files = Array.from({length: 8}, (_, index) => ({
    ...current.files[0]!, index, path: `part-${index}.mp4`, selected: index < 4, size: 3_500_000,
  }));
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: current}));
  const dialog = await openFiles(page);
  const total = dialog.locator('.astryx-layout-footer .torrent-total');
  // The wide-screen separator remains in the DOM but is hidden when stacked.
  await expect(total).toHaveText('14 MB', {useInnerText: true});
  await expect(total).toBeInViewport({ratio: 0.99});
  expect(await total.evaluate(el => {
    const range = document.createRange();
    range.selectNodeContents(el);
    return range.getClientRects().length;
  })).toBe(1);
});

test('Unit keeps its full 48px target on opening and when Tab reaches a clipped selector', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: manifest(true)}));
  const dialog = await openFiles(page);
  const unit = dialog.getByRole('combobox', {name: 'Unit'});
  const clearance = () => unit.evaluate(el => {
    const region = el.closest('[role="region"]')!.getBoundingClientRect();
    const selector = el.closest('.astryx-selector')!;
    const box = selector.getBoundingClientRect();
    const x = box.left + box.width / 2;
    if (box.height < 48 || ![box.top + 0.5, box.bottom - 0.5].every(y => selector.contains(document.elementFromPoint(x, y)))) return -1;
    return Math.min(box.top - region.top, region.bottom - box.bottom);
  });
  await expect.poll(clearance).toBeGreaterThanOrEqual(0);
  await dialog.getByRole('textbox', {name: 'Maximum size'}).focus();
  // A slightly shorter window leaves the center visible, so native Tab may not scroll.
  await page.setViewportSize({width: 320, height: 560});
  await page.keyboard.press('Tab');
  await expect(unit).toBeFocused();
  await expect.poll(clearance).toBeGreaterThanOrEqual(3);
});

test('Tab reveals the entire wrapped file row above the review footer', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const current = manifest(true);
  current.files = Array.from({length: 12}, (_, index) => ({
    ...current.files[0]!, index, path: index === 4 ? `clip-${'B'.repeat(80)}.mp4` : `clip-${index}.mp4`,
  }));
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: current}));
  const dialog = await openFiles(page);
  const list = dialog.getByRole('list', {name: 'Torrent files'});
  const region = dialog.getByRole('region', {name: 'Torrent file review'});
  const row = list.getByRole('listitem').nth(4);
  await list.getByRole('checkbox').nth(3).focus();
  // Leave the next checkbox visible but its last line behind the footer.
  const bounds = (await region.boundingBox())!;
  const bottom = bounds.y + bounds.height;
  const before = (await row.boundingBox())!;
  await region.evaluate((el, delta) => { el.scrollTop += delta; }, before.y + before.height - bottom - 16);
  await page.keyboard.press('Tab');
  await expect(row.getByRole('checkbox')).toBeFocused();
  // Compare in the same frame, including while the sheet is settling.
  await expect.poll(() => row.evaluate(el => {
    const viewport = el.closest('[role="region"]')!.getBoundingClientRect();
    const file = el.getBoundingClientRect();
    return file.top >= viewport.top - 1 && file.bottom <= viewport.bottom + 1;
  })).toBe(true);
});

test('a concurrent Start cannot replace an open review or silently change untouched choices', async ({page}) => {
  const current = manifest(true);
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: current}));
  const dialog = await openFiles(page);
  const first = dialog.getByRole('checkbox', {name: 'first.mp4'});
  await first.uncheck();
  current.review_required = false;
  current.files[1]!.selected = false;
  await expect(dialog.getByText(/Your choices are still shown/)).toBeVisible();
  await expect(first).not.toBeChecked();
  await expect(dialog.getByRole('checkbox', {name: 'second.mp4'})).toBeChecked();
  await expect(dialog.getByRole('button', {name: 'Start download'})).toBeDisabled();
});

test('a Save conflict keeps the draft until Cancel edits explicitly loads the new selection', async ({page}) => {
  const current = manifest(false);
  const saves: unknown[] = [];
  await page.route(`**${endpoint}/files`, route => {
    if (route.request().method() === 'GET') return route.fulfill({json: current});
    expect(route.request().method()).toBe('PUT');
    saves.push(route.request().postDataJSON());
    current.files[1]!.selected = false;
    return route.fulfill({status: 409, json: {error: {code: 'conflict', message: 'Selection changed.'}}});
  });
  const dialog = await openFiles(page);
  const edit = dialog.getByRole('button', {name: 'Edit selection'});
  await edit.click();
  const first = dialog.getByRole('checkbox', {name: 'first.mp4'});
  const second = dialog.getByRole('checkbox', {name: 'second.mp4'});
  await first.uncheck();
  const save = dialog.getByRole('button', {name: 'Save selection'});
  await save.click();
  await expect(dialog.getByText(/Your choices are still shown/)).toBeVisible();
  await expect(save).toBeDisabled();
  await expect(first).not.toBeChecked();
  await expect(second).toBeChecked();
  expect(saves).toEqual([{indices: [1], expected_selected: [0, 1]}]);
  await dialog.getByRole('button', {name: 'Cancel edits'}).click();
  await expect(dialog.getByRole('group', {name: 'second.mp4'})).toHaveAccessibleDescription(/Skipped/);
  await edit.click();
  await expect(first).toBeChecked();
  await expect(second).not.toBeChecked();
});

test('a lost Start reply blocks retry until a successful recheck and never resends automatically', async ({page}) => {
  const current = manifest(true, false);
  const starts: unknown[] = [];
  let offline = false;
  await page.route(`**${endpoint}/files`, route => offline ? route.fulfill({status: 503}) : route.fulfill({json: current}));
  await page.route(`**${endpoint}/start`, route => {
    starts.push(route.request().postDataJSON());
    offline = true;
    return route.abort('connectionreset');
  });
  const dialog = await openFiles(page);
  const first = dialog.getByRole('checkbox', {name: 'first.mp4'});
  const start = dialog.getByRole('button', {name: 'Start download'});
  await first.check();
  await start.click();
  await expect(dialog.getByText(/may have gone through/)).toBeVisible();
  await expect(dialog.getByText('Files could not be refreshed')).toBeVisible();
  await expect(start).toBeDisabled();
  offline = false;
  await dialog.getByRole('button', {name: 'Try again'}).click();
  await expect(start).toBeEnabled();
  await expect(first).toBeChecked();
  expect(starts).toEqual([{indices: [0], expected_selected: []}]);
});

test('a lost Skip reply rechecks the server selection before another action', async ({page}) => {
  const current = manifest(false);
  let attempts = 0;
  await page.route(`**${endpoint}/files`, route => route.fulfill({json: current}));
  await page.route(`**${endpoint}/files/0/skip`, route => {
    attempts++;
    current.files[0]!.selected = false;
    return route.abort('connectionreset');
  });
  const dialog = await openFiles(page);
  const skip = dialog.getByRole('button', {name: 'Skip first.mp4'});
  await skip.click();
  await expect(dialog.getByText(/may have gone through/)).toBeVisible();
  await expect(dialog.getByRole('group', {name: 'first.mp4'})).toHaveAccessibleDescription(/Skipped/);
  await expect(skip).toHaveCount(0);
  await expect(dialog.getByRole('button', {name: 'Skip second.mp4'})).toBeDisabled();
  expect(attempts).toBe(1);
});
