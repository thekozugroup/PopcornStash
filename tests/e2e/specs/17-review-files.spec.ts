import {expect, test, type Page} from '@playwright/test';
import {env} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

async function openPicker(page: Page, review = true, fileCount = 2) {
  const download = {
    id: 'picker-fixture', kind: 'torrent', name: 'Picker fixture', source: '', state: 'paused', error: 'Ready to choose files.',
    progress: 0, total_bytes: 2_500_000, done_bytes: 0, down_bps: 0, up_bps: 0, peers: 0, eta_s: null,
    created_at: 1, completed_at: null, item_ids: [], destinations: [],
  };
  const files = Array.from({length: fileCount}, (_, index) => ({
    index, path: `clip-${index}.mp4`, size: index === 0 ? 500_000 : 2_000_000, kind: 'video', selected: index === 0,
  }));
  await page.route(url => url.pathname === '/api/downloads', route => route.fulfill({json: {items: [download]}}));
  await page.route(`**/api/downloads/${download.id}/files`, route => {
    if (route.request().method() === 'PUT') return route.fulfill({status: 409, json: {error: {code: 'conflict', message: 'Changed.'}}});
    return route.fulfill({json: {ready: true, review_required: review, files}});
  });
  await page.goto('/downloads');
  await page.getByRole('button', {name: 'Review files for Picker fixture'}).click();
  const dialog = page.getByRole('dialog');
  const list = dialog.getByRole('list', {name: 'Torrent files'});
  await expect(list).toBeVisible();
  return {
    dialog, list, first: list.getByRole('checkbox', {name: 'clip-0.mp4'}),
    minimum: dialog.getByRole('textbox', {name: 'Minimum size'}),
    filter: dialog.getByRole('button', {name: 'Filter', exact: true}),
    start: dialog.getByRole('button', {name: 'Start download'}),
  };
}

test.describe('compact torrent review', () => {
  test.use({hasTouch: true, isMobile: true});

  test('the selection separator appears only when count and size share a line', async ({page}) => {
    await page.setViewportSize({width: 680, height: 380});
    const {dialog, list, start} = await openPicker(page, true, 120);
    const summary = dialog.getByRole('status').filter({hasText: '1 of 120 selected'});
    const total = summary.locator('.torrent-total');
    const dot = summary.locator('.torrent-separator');
    for (const [width, height, scale] of [
      [680, 380, 100], [680, 380, 125], [375, 720, 100],
      [375, 720, 150], [320, 568, 100], [320, 568, 200],
    ] as const) {
      await page.setViewportSize({width, height});
      await page.evaluate(percent => { document.documentElement.style.fontSize = percent + '%'; }, scale);
      await page.evaluate(() => document.fonts.ready);
      await expect(total).toContainText('500 KB');
      await expect(total).toBeInViewport({ratio: 0.99});
      await expect(start).toBeInViewport({ratio: 0.99});
      const size = (await total.boundingBox())!;
      const stacked = size.y > (await summary.boundingBox())!.y + size.height / 2;
      if (stacked) await expect(dot).not.toBeInViewport({ratio: 0.01});
      else await expect(dot).toBeInViewport({ratio: 0.99});
    }
    await dialog.getByRole('button', {name: 'View files'}).tap();
    await expect(list).toBeFocused();
    await page.keyboard.press('Tab');
    await page.keyboard.press('Space');
    await expect(start).toBeDisabled();
    await expect(dialog.getByText('Select a file.', {exact: true})).toBeVisible();
  });
});

test('View files skips filters at large text without applying the draft', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const {dialog, list, first, minimum, start} = await openPicker(page);
  await page.evaluate(async () => {
    document.documentElement.style.fontSize = '200%';
    await document.fonts.ready;
  });
  const region = dialog.getByRole('region', {name: 'Torrent file review'});
  await expect(dialog).toHaveAccessibleName('Review torrent');
  await expect(region.getByRole('group', {name: 'File types'})).toBeInViewport({ratio: 0.99});
  expect((await region.boundingBox())!.height).toBeGreaterThan(568 / 2);
  const jump = dialog.getByRole('button', {name: 'View files'});
  await expect(jump).toBeInViewport({ratio: 0.99});
  await expect(start).toBeInViewport({ratio: 0.99});
  await minimum.fill('2');
  await jump.press('Enter');
  await expect(list).toBeFocused();
  await expect(list.getByRole('listitem').first()).toBeInViewport();
  await page.keyboard.press('Tab');
  await expect(first).toBeFocused();
  await expect(first).not.toHaveAttribute('aria-keyshortcuts');
  await expect(first).toBeChecked();
  await page.keyboard.press('Space');
  await expect(first).not.toBeChecked();
  await page.keyboard.press('Tab');
  const second = list.getByRole('checkbox', {name: 'clip-1.mp4'});
  await expect(second).toBeFocused();
  await page.keyboard.press('Space');
  await expect(second).toBeChecked();
  await expect(start).toBeDisabled();
  await expect(minimum).toHaveValue('2');
});

test('Home and End jump from long file lists without changing selections or taking modified keys', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const {dialog, list, filter, start, first} = await openPicker(page, true, 120);
  const hint = dialog.getByRole('region', {name: 'Torrent file review'}).getByText('Home to filters · End to actions');
  await expect(list).toHaveAccessibleDescription(/Home to filters.*End to actions/);
  await dialog.getByRole('button', {name: 'View files'}).press('Enter');
  await expect(hint).toBeInViewport({ratio: 0.99});
  const checks = list.getByRole('checkbox');
  await expect(checks).toHaveCount(100);
  await checks.nth(48).focus();
  await page.keyboard.press('Tab');
  const middle = checks.nth(49);
  await expect(middle).toBeFocused();
  await expect(middle).toHaveAttribute('aria-keyshortcuts', 'Home End');
  await expect(start).toBeInViewport({ratio: 0.99});
  await page.keyboard.press('Shift+Home');
  await expect(middle).toBeFocused();
  await page.keyboard.press('Home');
  await expect(filter).toBeFocused();
  await expect(filter).toBeInViewport({ratio: 0.99});
  await dialog.getByRole('button', {name: 'Show more'}).click();
  await checks.nth(110).press('End');
  await expect(start).toBeFocused();
  await expect(start).toBeInViewport({ratio: 0.99});
  await expect(first).toBeChecked();
  await first.press('Space');
  await expect(start).toBeDisabled();
  await page.keyboard.press('End');
  await expect(dialog.getByRole('button', {name: 'View files'})).toBeFocused();
  await expect(first).not.toBeChecked();
});

test('99 files keep Start in view and support jumps without stealing text keys at 200%', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const {dialog, list, first, filter, start} = await openPicker(page, true, 99);
  await page.evaluate(async () => {
    document.documentElement.style.fontSize = '200%';
    await document.fonts.ready;
  });
  const search = dialog.getByRole('textbox', {name: 'Find files in this torrent'});
  await search.fill('clip');
  // macOS may use Home/End to scroll instead of moving the text caret.
  // Preserve the native behavior on the test host, whichever it is.
  const reference = await dialog.evaluateHandle(parent => {
    const input = document.createElement('input');
    input.value = 'clip';
    input.style.position = 'absolute';
    parent.appendChild(input);
    return input;
  });
  try {
    for (const key of ['Home', 'End']) {
      await reference.evaluate(el => el.setSelectionRange(2, 2));
      await reference.press(key);
      const nativePosition = await reference.evaluate(el => el.selectionStart);
      await search.evaluate(el => (el as HTMLInputElement).setSelectionRange(2, 2));
      await search.press(key);
      await expect(search).toBeFocused();
      expect(await search.evaluate(el => (el as HTMLInputElement).selectionStart)).toBe(nativePosition);
    }
  } finally {
    await reference.evaluate(el => el.remove());
    await reference.dispose();
  }
  const checks = list.getByRole('checkbox');
  await checks.nth(48).focus();
  await page.keyboard.press('Tab');
  await expect(checks.nth(49)).toBeFocused();
  await expect(checks.nth(49)).toHaveAttribute('aria-keyshortcuts', 'Home End');
  await expect(start).toBeInViewport({ratio: 0.99});
  await page.keyboard.press('End');
  await expect(start).toBeFocused();
  await first.press('Home');
  await expect(filter).toBeFocused();
  await search.fill('clip-0');
  await expect(first).not.toHaveAttribute('aria-keyshortcuts');
});

test('Back to filters is distinct from Filter at phone width', async ({page}) => {
  await page.setViewportSize({width: 390, height: 844});
  const {dialog, filter, start} = await openPicker(page);
  const back = dialog.getByRole('button', {name: 'Back to filters'});
  await expect(back).toHaveText('Back to filters', {useInnerText: true});
  await expect(back).toBeInViewport({ratio: 0.99});
  await expect(start).toBeInViewport({ratio: 0.99});
  await back.click();
  await expect(filter).toBeFocused();
});

test('Back to filters reveals Filter in landscape without applying changes', async ({page}) => {
  await page.setViewportSize({width: 680, height: 380});
  const {dialog, list, minimum, first, start, filter} = await openPicker(page);
  await page.evaluate(() => { document.documentElement.style.fontSize = '125%'; });
  await minimum.fill('2');
  await dialog.getByRole('button', {name: 'View files'}).click();
  await expect(list).toBeFocused();
  const back = dialog.getByRole('button', {name: 'Back to filters'});
  await expect(back).toBeInViewport({ratio: 0.99});
  await back.press('Enter');
  await expect(filter).toBeFocused();
  await expect(filter).toBeInViewport({ratio: 0.99});
  await expect(minimum).toHaveValue('2');
  await expect(first).toBeChecked();
  await expect(start).toBeDisabled();
});

test('reverting or discarding filters keeps manual choices and restores Start', async ({page}) => {
  const {dialog, first, minimum, filter, start} = await openPicker(page);
  const discard = dialog.getByRole('button', {name: 'Discard filter changes'});
  const videos = dialog.getByRole('checkbox', {name: 'Videos'});
  await videos.uncheck();
  await expect(start).toBeDisabled();
  await videos.check();
  await expect(discard).toHaveCount(0);
  await expect(start).toBeEnabled();

  await minimum.fill('1.5');
  await filter.click();
  await expect(first).not.toBeChecked();
  await minimum.fill('3');
  await first.check();
  await expect(start).toBeDisabled();
  await minimum.fill('1,50');
  await expect(start).toBeEnabled();
  await expect(first).toBeChecked();
  await videos.uncheck();
  await minimum.fill('-1');
  await filter.click();
  await expect(minimum).toBeFocused();
  await discard.press('Enter');
  await expect(minimum).toHaveValue('1.5');
  await expect(minimum).not.toHaveAttribute('aria-invalid', 'true');
  await expect(videos).toBeChecked();
  await expect(first).toBeChecked();
  await expect(start).toBeEnabled();
});

test('Filter protects manual choices hidden by search until replacement is confirmed', async ({page}) => {
  const {dialog, list, first, minimum, filter, start} = await openPicker(page);
  const search = dialog.getByRole('textbox', {name: 'Find files in this torrent'});
  const second = list.getByRole('checkbox', {name: 'clip-1.mp4'});
  await second.check();
  await search.fill('clip-0');
  await expect(second).toHaveCount(0);
  await dialog.getByRole('textbox', {name: 'Maximum size'}).fill('1');
  await filter.press('Enter');
  const prompt = page.getByRole('alertdialog', {name: 'Replace manual choices?'});
  await expect(prompt.getByRole('button', {name: 'Keep choices'})).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(filter).toBeFocused();
  await expect(start).toBeDisabled();
  await search.clear();
  await expect(second).toBeChecked();
  await filter.click();
  await prompt.getByRole('button', {name: 'Replace'}).click();
  await expect(second).not.toBeChecked();
  await expect(first).toBeChecked();
  await expect(start).toBeEnabled();
  await first.uncheck();
  await minimum.fill('0');
  await filter.click();
  await expect(prompt).toBeVisible();
});

test('review checkboxes have 48 whole hittable pixels at fractional row edges', async ({page}) => {
  await page.setViewportSize({width: 390, height: 844});
  const {dialog} = await openPicker(page);
  for (const name of ['Videos', 'clip-0.mp4']) {
    const checkbox = page.getByRole('checkbox', {name});
    const row = dialog.locator('[data-astryx-pressable]').filter({has: checkbox});
    await row.scrollIntoViewIfNeeded();
    const box = (await row.boundingBox())!;
    const top = Math.ceil(box.y);
    expect(Math.floor(box.y + box.height) - top).toBeGreaterThanOrEqual(48);
    await row.click({position: {x: box.width - 4, y: top - box.y + 0.5}});
    await expect(checkbox).not.toBeChecked();
    await row.click({position: {x: box.width - 4, y: 47.5}});
    await expect(checkbox).toBeChecked();
  }
});

test('size errors span the row and bounds stack at 320px with enlarged text', async ({page}) => {
  await page.setViewportSize({width: 390, height: 844});
  const {dialog, minimum, filter} = await openPicker(page);
  const maximum = dialog.getByRole('textbox', {name: 'Maximum size'});
  await minimum.fill('2');
  await maximum.fill('1');
  await filter.click();
  const error = dialog.locator('.astryx-field-status').filter({hasText: /at least the minimum/});
  for (const [width, scale] of [[390, 100], [320, 100], [320, 200]] as const) {
    if (width === 320) {
      await page.setViewportSize({width: 320, height: 568});
      await page.evaluate(value => { document.documentElement.style.fontSize = value + '%'; }, scale);
      await filter.press('Enter');
    }
    await expect(maximum).toBeFocused();
    await expect(dialog.getByText('Maximum size', {exact: true})).toBeInViewport({ratio: 0.99});
    await expect(maximum).toBeInViewport({ratio: 0.99});
    if (width === 390) await expect(dialog.getByText('Minimum size', {exact: true})).toBeInViewport({ratio: 0.99});
    await expect(error).toBeInViewport();
    const min = (await minimum.boundingBox())!;
    const max = (await maximum.boundingBox())!;
    if (width === 320) expect(max.y).toBeGreaterThan(min.y + min.height);
    else expect(max.y).toBeCloseTo(min.y, 0);
    expect((await error.boundingBox())!.width).toBeCloseTo((await dialog.locator('.torrent-size-fields').boundingBox())!.width, 0);
  }
});

test('ambiguous sizes require confirmation before replacing choices', async ({page}) => {
  const {dialog, minimum, first, filter, start} = await openPicker(page);
  await minimum.fill('1,000');
  await expect(dialog.getByText(/Enter 1000 for one thousand/)).toBeVisible();
  await expect(filter).toBeDisabled();
  await expect(start).toBeDisabled();
  const confirm = dialog.getByRole('checkbox', {name: 'Use minimum 1 MB'});
  await dialog.getByRole('button', {name: 'Back to filters'}).press('Enter');
  await expect(confirm).toBeFocused();
  await confirm.check();
  await minimum.fill('2.000');
  await expect(filter).toBeDisabled();
  await dialog.getByRole('checkbox', {name: 'Use minimum 2 MB'}).check();
  await expect(first).toBeChecked();
  await filter.click();
  await expect(dialog.getByText(/Filter matched 1 file/)).toBeInViewport();
  await expect(first).not.toBeChecked();
  await expect(dialog.getByRole('checkbox', {name: 'clip-1.mp4'})).toBeChecked();
  await expect(start).toBeEnabled();
});

test('Filter focuses and describes invalid sizes and collapsed names', async ({page}) => {
  const {dialog, minimum, first, filter, start} = await openPicker(page);
  await minimum.fill('1,000.5');
  await filter.click();
  await expect(minimum).toBeFocused();
  await expect(minimum).toHaveAttribute('aria-invalid', 'true');
  await expect(minimum).toHaveAccessibleDescription(/without thousands separators/);
  await minimum.fill('1,5');
  await expect(minimum).not.toHaveAttribute('aria-invalid', 'true');
  await expect(dialog.getByText(/minimum 1\.5 MB/)).toBeVisible();
  const maximum = dialog.getByRole('textbox', {name: 'Maximum size'});
  await maximum.fill('1');
  await filter.click();
  await expect(maximum).toBeFocused();
  await expect(maximum).toHaveAccessibleDescription(/at least the minimum/);
  await maximum.clear();
  const toggle = dialog.getByRole('button', {name: /Name filters/});
  const exclude = dialog.getByRole('textbox', {name: 'Name excludes'});
  await toggle.click();
  await exclude.fill('...');
  await toggle.click();
  await expect(exclude).toBeHidden();
  await filter.click();
  await expect(exclude).toBeFocused();
  await expect(exclude).toHaveAttribute('aria-invalid', 'true');
  await expect(exclude).toHaveAccessibleDescription(/letters or numbers/);
  await expect(first).toBeChecked();
  await expect(start).toBeDisabled();
});

test('Save conflicts point to Cancel edits and retain manual choices', async ({page}) => {
  await page.setViewportSize({width: 320, height: 568});
  const {dialog, list} = await openPicker(page, false);
  await dialog.getByRole('button', {name: 'Edit selection'}).click();
  const second = list.getByRole('checkbox', {name: 'clip-1.mp4'});
  await second.check();
  await dialog.getByRole('button', {name: 'Save selection'}).press('Enter');
  const recovery = dialog.getByRole('alert').filter({hasText: /Choose Cancel edits/});
  await expect(recovery).toBeFocused();
  await expect(recovery).toBeInViewport();
  await expect(recovery).toHaveAccessibleDescription(/Choose Cancel edits/);
  await expect(second).toBeChecked();
  await page.keyboard.press('Tab');
  await expect(dialog.getByRole('button', {name: 'Cancel edits'})).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(list.getByRole('group', {name: 'clip-1.mp4'})).toHaveAccessibleDescription(/Skipped/);
});
