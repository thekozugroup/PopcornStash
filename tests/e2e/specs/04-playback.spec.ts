/**
 * Playback: direct play of browser-friendly files, HLS transcoding for the
 * rest, and saved progress feeding "Continue watching".
 *
 * Playwright's Chromium is an open-source build without H.264/AAC decoders.
 * Where a check needs the browser to decode H.264 (an H.264 file, or any HLS
 * stream, which is always H.264), the test proves everything up to decoding:
 * the server's decision, the bytes or segments the player fetched, and (for
 * HLS) that ffprobe reads the served segment as H.264/AAC. Set E2E_CHROMIUM to a
 * Chrome binary with proprietary codecs to run the full decode checks too.
 * The VP9/Opus MP4 in the sample stash plays fully in every Chromium.
 */
import {execFileSync} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import {expect, test, type Page} from '@playwright/test';
import {LIBRARY, env, findItem, showPath} from '../helpers/env';

test.use({storageState: async ({}, use) => use(env.ownerState)});

async function canDecodeH264(page: Page): Promise<boolean> {
  return page.evaluate(
    () =>
      document.createElement('video').canPlayType('video/mp4; codecs="avc1.42E01E, mp4a.40.2"') !== '' &&
      typeof MediaSource !== 'undefined' &&
      MediaSource.isTypeSupported('video/mp4; codecs="avc1.42E01E, mp4a.40.2"'),
  );
}

function video(page: Page) {
  return page.locator('video');
}

async function currentTime(page: Page): Promise<number> {
  return video(page).evaluate((element: HTMLVideoElement) => element.currentTime);
}

async function openAndPlay(page: Page, id: string) {
  await page.goto(`/item/${id}`);
  const decision = page.waitForResponse(
    response => response.url().endsWith(`/api/items/${id}/playback`) && response.request().method() === 'POST',
  );
  await page.getByRole('button', {name: /^(Play|Resume from)/}).first().click();
  const response = await decision;
  expect(response.status()).toBe(200);
  return (await response.json()) as {mode: 'direct' | 'hls'; url: string; session_id?: string};
}

test('a browser-friendly MP4 plays directly from the original file', async ({page}) => {
  const paperBoats = await findItem(page.request, 'Paper Boats');
  await page.goto('/');
  const h264 = await canDecodeH264(page);

  const fileResponse = page.waitForResponse(response => response.url().includes(`/api/items/${paperBoats.id}/file`));
  const decision = await openAndPlay(page, paperBoats.id);
  expect(decision.mode).toBe('direct');
  expect(decision.url).toContain(`/api/items/${paperBoats.id}/file`);
  // The browser streams the original with range requests.
  const file = await fileResponse;
  expect([200, 206]).toContain(file.status());
  expect(file.headers()['content-type']).toBe('video/mp4');
  expect(file.headers()['accept-ranges']).toBe('bytes');
  const range = await page.request.get(decision.url, {headers: {Range: 'bytes=100-199'}});
  expect(range.status()).toBe(206);
  expect(range.headers()['content-range']).toMatch(/^bytes 100-199\/\d+$/);
  expect((await range.body()).length).toBe(100);

  if (h264) {
    await expect.poll(() => currentTime(page), {timeout: 15_000}).toBeGreaterThan(0.5);
  } else {
    test.info().annotations.push({
      type: 'note',
      description: 'This Chromium cannot decode H.264; the H.264 MP4 was checked up to the bytes served.',
    });
    // The player says so plainly instead of spinning forever.
    await expect(page.getByText('This video could not be played in this browser.', {exact: false})).toBeVisible({
      timeout: 20_000,
    });
  }

  // A VP9/Opus MP4 is direct-playable everywhere: it really plays.
  const tin = await findItem(page.request, 'Tin Lighthouse');
  const tinFile = page.waitForResponse(response => response.url().includes(`/api/items/${tin.id}/file`));
  const tinDecision = await openAndPlay(page, tin.id);
  expect(tinDecision.mode).toBe('direct');
  expect([200, 206]).toContain((await tinFile).status());
  await expect.poll(() => currentTime(page), {timeout: 15_000}).toBeGreaterThan(1);
  expect(await video(page).evaluate((element: HTMLVideoElement) => element.videoWidth)).toBe(320);
});

test('an HEVC/AC-3 MKV is transcoded to HLS on the fly', async ({page}) => {
  const orchard = await findItem(page.request, 'Glass Orchard');
  await page.goto('/');
  const h264 = await canDecodeH264(page);

  // The player ends the server's stream session when it stops (a playback error, or leaving the page).
  const ended = page.waitForRequest(
    request => /\/api\/stream\/[0-9a-f]{32}$/.test(request.url()) && request.method() === 'DELETE',
    {timeout: 50_000},
  );
  const playlist = page.waitForResponse(response => /\/api\/stream\/[0-9a-f]{32}\/index\.m3u8$/.test(response.url()));
  const segment = page.waitForResponse(response => /\/api\/stream\/[0-9a-f]{32}\/\d+\.ts$/.test(response.url()), {
    timeout: 40_000,
  });
  const decision = await openAndPlay(page, orchard.id);
  expect(decision.mode).toBe('hls');
  expect(decision.session_id).toMatch(/^[0-9a-f]{32}$/);

  const playlistResponse = await playlist;
  expect(playlistResponse.status()).toBe(200);
  const m3u8 = await playlistResponse.text();
  expect(m3u8).toContain('#EXTM3U');
  expect(m3u8).toContain('#EXT-X-ENDLIST');
  expect(m3u8).toMatch(/#EXTINF:6(\.0+)?,/);

  const segmentResponse = await segment;
  expect(segmentResponse.status()).toBe(200);
  // Fetched again rather than read from the player's response: a browser that plays the
  // stream as a media element keeps no response body for DevTools to hand back.
  const body = await (await page.request.get(segmentResponse.url())).body();
  expect(body.length).toBeGreaterThan(1000);
  // MPEG-TS packets start with the 0x47 sync byte every 188 bytes.
  expect(body[0]).toBe(0x47);
  expect(body[188]).toBe(0x47);

  if (h264) {
    await expect.poll(() => currentTime(page), {timeout: 30_000}).toBeGreaterThan(0.5);
  } else {
    test.info().annotations.push({
      type: 'note',
      description: 'This Chromium cannot decode H.264; the HLS segment was verified with ffprobe instead.',
    });
    const file = path.join(test.info().outputDir, 'segment.ts');
    fs.mkdirSync(path.dirname(file), {recursive: true});
    fs.writeFileSync(file, body);
    const probe = JSON.parse(
      execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'stream=codec_name,width,height', '-of', 'json', file], {
        encoding: 'utf8',
      }),
    ) as {streams: {codec_name: string; width?: number; height?: number}[]};
    expect(probe.streams.map(stream => stream.codec_name).sort()).toEqual(['aac', 'h264']);
    expect(probe.streams.find(stream => stream.codec_name === 'h264')).toMatchObject({width: 320, height: 180});
    await expect(page.getByText('This video could not be played in this browser.', {exact: false})).toBeVisible({
      timeout: 20_000,
    });
  }

  await page.goto('/');
  expect((await ended).url()).toContain(`/api/stream/${decision.session_id}`);
});

test('progress is saved while watching and Home offers to continue', async ({page}) => {
  const tin = await findItem(page.request, 'Tin Lighthouse');
  const decision = await openAndPlay(page, tin.id);
  expect(decision.mode).toBe('direct');
  await expect.poll(() => currentTime(page), {timeout: 15_000}).toBeGreaterThan(0.2);

  // Skip ahead past the 30 s mark, watch a little, then pause: pausing saves progress.
  await video(page).evaluate((element: HTMLVideoElement) => {
    element.currentTime = 31;
  });
  // Progress is rounded to tenths. Wait for the save to finish before Home reads it.
  await expect.poll(() => currentTime(page), {timeout: 15_000}).toBeGreaterThan(32.1);
  const saved = page.waitForRequest(
    request => request.url().endsWith(`/api/items/${tin.id}/progress`) && request.method() === 'PUT',
  );
  await video(page).evaluate((element: HTMLVideoElement) => element.pause());
  const request = await saved;
  expect((await request.response())?.status()).toBe(204);
  const body = request.postDataJSON() as {position_s: number; duration_s: number};
  expect(body.position_s).toBeGreaterThan(32);
  expect(body.duration_s).toBeCloseTo(45, 0);

  await page.goto('/');
  const shelf = page.getByRole('region', {name: 'Continue watching'});
  await expect(shelf).toBeVisible();
  const tile = shelf.getByRole('link', {name: /^Resume Tin Lighthouse/});
  await expect(tile).toBeVisible();
  await expect(tile).toHaveAttribute('href', `/item/${tin.id}`);
  const suggestions = page.getByRole('list', {name: 'Suggested for you', exact: true});
  await expect(suggestions).toBeVisible();
  await expect(suggestions.getByRole('link', {name: /Tin Lighthouse/})).toHaveCount(0);

  // The Continue watching tile resumes in one action, including short clips.
  await tile.click();
  await expect(page).toHaveURL(`/item/${tin.id}`);
  await expect.poll(() => currentTime(page), {timeout: 15_000}).toBeGreaterThan(33);
});

test('scrubbing previews the destination, reuses recent frames and seeks only on release', async ({page}) => {
  const item = await findItem(page.request, 'Tin Lighthouse');
  await openAndPlay(page, item.id);
  await expect.poll(() => video(page).evaluate(element => (element as HTMLVideoElement).readyState)).toBeGreaterThanOrEqual(2);
  const start = await video(page).evaluate((element: HTMLVideoElement) => {
    element.pause();
    return element.currentTime;
  });

  const controls = page.getByRole('group', {name: 'Playback controls'});
  const timeline = controls.locator('.astryx-slider-control').first();
  await timeline.scrollIntoViewIfNeeded();
  const track = await timeline.boundingBox();
  if (!track) throw new Error('Position slider has no visible track');
  const at = (fraction: number) => track.x + track.width * fraction;
  const y = track.y + track.height / 2;
  const frame = controls.locator('img');
  let requests = 0;
  page.on('request', request => {
    if (request.url().includes(`/api/items/${item.id}/preview?`)) requests++;
  });

  const frameAt = async (fraction: number, previous?: string) => {
    await page.mouse.move(at(fraction), y);
    await expect.poll(() => frame.evaluateAll((images, oldUrl) => {
      const image = images[0] as HTMLImageElement | undefined;
      return Boolean(image?.complete && image.naturalWidth && image.currentSrc !== oldUrl);
    }, previous)).toBe(true);
    return frame.evaluate((image: HTMLImageElement) => image.currentSrc);
  };
  const first = await frameAt(0.25);
  const second = await frameAt(0.65, first);
  const fetched = requests;
  expect(await frameAt(0.25, second)).toBe(first);
  expect(requests).toBe(fetched);
  expect(await currentTime(page)).toBe(start);

  await page.mouse.down();
  await page.mouse.move(at(0.8), y, {steps: 5});
  expect(await currentTime(page)).toBe(start);
  await page.mouse.up();
  const duration = await video(page).evaluate((element: HTMLVideoElement) => element.duration);
  await expect.poll(() => currentTime(page)).toBeGreaterThan(duration * 0.7);
});

test('a show offers Resume only when the player will pick up part-way', async ({page, baseURL}) => {
  // A few seconds into the first episode: the player starts it over (under 15 s), so the
  // show page must not promise to resume it.
  const first = await findItem(page.request, 'The Lantern Keepers S01E01');
  const saved = await page.request.put(`/api/items/${first.id}/progress`, {
    data: {position_s: 2, duration_s: 4},
    headers: {Origin: baseURL ?? ''},
  });
  expect(saved.status()).toBe(204);
  await page.goto(showPath(LIBRARY.shows, 'The Lantern Keepers'));
  await expect(page.getByRole('button', {name: 'Play S01E01'})).toBeVisible();
  await expect(page.getByRole('button', {name: /^Resume/})).toHaveCount(0);
  // The line under the button names the episode without promising time left.
  await expect(page.getByText('Episode 1', {exact: true}).first()).toBeVisible();
  await expect(page.getByText(/Episode 1(,| ·) .*left$/)).toHaveCount(0);
  // The episode's own page agrees: it plays from the start.
  await page.goto(`/item/${first.id}`);
  await expect(page.getByRole('button', {name: 'Play', exact: true})).toBeVisible();
});

test('HLS segments line up and a stream can start part way through', async ({page, baseURL}) => {
  const orchard = await findItem(page.request, 'Glass Orchard');
  const caps = {video_codecs: ['h264'], audio_codecs: ['aac'], hdr: false};
  const origin = {Origin: baseURL ?? ''};
  const probeSegment = (body: Buffer, name: string) => {
    const file = path.join(test.info().outputDir, name);
    fs.mkdirSync(path.dirname(file), {recursive: true});
    fs.writeFileSync(file, body);
    const out = JSON.parse(
      execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'format=start_time,duration:stream=codec_name', '-of', 'json', file], {
        encoding: 'utf8',
      }),
    ) as {format: {start_time: string; duration: string}; streams: {codec_name: string}[]};
    return {start: Number(out.format.start_time), duration: Number(out.format.duration), codecs: out.streams.map(s => s.codec_name).sort()};
  };

  // From the start: two 6 s segments for the 8 s clip, timestamps at 10 + 6n.
  const started = await page.request.post(`/api/items/${orchard.id}/playback`, {data: caps, headers: origin});
  const session = (await started.json()) as {mode: string; url: string; session_id: string};
  expect(session.mode).toBe('hls');
  const playlist = await (await page.request.get(session.url)).text();
  const segments = playlist.split('\n').filter(line => line && !line.startsWith('#'));
  expect(segments).toEqual(['0.ts', '1.ts']);
  for (const [index, name] of segments.entries()) {
    const response = await page.request.get(new URL(name, new URL(session.url, baseURL)).toString());
    expect(response.status(), name).toBe(200);
    const info = probeSegment(await response.body(), `full-${name}`);
    expect(info.codecs).toEqual(['aac', 'h264']);
    expect(info.start).toBeCloseTo(10 + 6 * index, 0);
  }
  expect((await page.request.delete(`/api/stream/${session.session_id}`, {headers: origin})).status()).toBe(204);
  expect((await page.request.get(session.url)).status()).toBe(404);

  // Resuming at 6 s starts ffmpeg at the second segment; it still lines up with the first run.
  const resumed = await page.request.post(`/api/items/${orchard.id}/playback`, {data: {...caps, start_s: 6}, headers: origin});
  const second = (await resumed.json()) as {mode: string; url: string; session_id: string};
  expect(second.mode).toBe('hls');
  const segment = await page.request.get(new URL('1.ts', new URL(second.url, baseURL)).toString());
  expect(segment.status()).toBe(200);
  const info = probeSegment(await segment.body(), 'resumed-1.ts');
  expect(info.codecs).toEqual(['aac', 'h264']);
  expect(info.start).toBeCloseTo(16, 0);
  expect(info.duration).toBeGreaterThan(1);
  await page.request.delete(`/api/stream/${second.session_id}`, {headers: origin});
});

test('resuming a converted video starts at the resume point, even where the browser offers native HLS', async ({
  page,
  baseURL,
}) => {
  // Chrome answers "maybe" for native HLS now. Its player loads the start of the stream
  // and only then seeks, which made the server restart ffmpeg twice on every resume.
  // Every Chromium is told the same here, so the player must still pick hls.js, which
  // starts at the resume point.
  await page.addInitScript(() => {
    const original = HTMLMediaElement.prototype.canPlayType;
    HTMLMediaElement.prototype.canPlayType = function (type: string) {
      return /mpegurl/i.test(type) ? 'maybe' : original.call(this, type);
    };
  });
  // A minute of HEVC/AC-3, so it is converted and long enough to resume part way.
  const name = 'Quiet.Harbor.2017.720p.WEB.x265.mkv';
  const made = path.join(env.work, name);
  execFileSync('ffmpeg', [
    '-nostdin', '-hide_banner', '-loglevel', 'error', '-y',
    '-f', 'lavfi', '-i', 'testsrc2=size=320x180:rate=24:duration=60',
    '-f', 'lavfi', '-i', 'sine=frequency=520:sample_rate=48000:duration=60',
    '-map', '0:v', '-map', '1:a', '-c:v', 'libx265', '-preset', 'ultrafast', '-crf', '32', '-pix_fmt', 'yuv420p',
    '-x265-params', 'log-level=error', '-c:a', 'ac3', '-b:a', '96k', '-shortest', made,
  ]);
  const hourAgo = new Date(Date.now() - 3_600_000);
  fs.utimesSync(made, hourAgo, hourAgo);
  fs.renameSync(made, path.join(env.stash, 'Inbox', name));
  let id = '';
  await expect
    .poll(
      async () => {
        // Probed (its length known) before it can be streamed.
        const item = (await findItem(page.request, 'Quiet Harbor').catch(() => null)) as {
          id: string;
          duration_s?: number | null;
        } | null;
        id = item && (item.duration_s ?? 0) > 50 ? item.id : '';
        return id;
      },
      {timeout: 90_000},
    )
    .not.toBe('');
  const saved = await page.request.put(`/api/items/${id}/progress`, {
    data: {position_s: 36, duration_s: 60},
    headers: {Origin: baseURL ?? ''},
  });
  expect(saved.status()).toBe(204);

  const requested: string[] = [];
  page.on('request', request => {
    const match = /\/api\/stream\/[0-9a-f]{32}\/(.+)$/.exec(request.url());
    if (match?.[1]) requested.push(match[1]);
  });
  const logBefore = fs.readFileSync(env.serverLog, 'utf8').length;
  const firstSegment = page.waitForRequest(request => /\/api\/stream\/[0-9a-f]{32}\/\d+\.ts$/.test(request.url()), {
    timeout: 40_000,
  });
  await page.goto(`/item/${id}`);
  await page.getByRole('button', {name: 'Resume from 0:36'}).click();
  // 36 s is the start of the seventh 6 s segment.
  expect((await firstSegment).url()).toMatch(/\/6\.ts$/);
  if (await canDecodeH264(page)) {
    await expect.poll(() => currentTime(page), {timeout: 30_000}).toBeGreaterThan(37);
  } else {
    // Nothing decodes here, but whatever else the player asked for is in by now.
    await expect(page.getByText('This video could not be played in this browser.', {exact: false})).toBeVisible({
      timeout: 20_000,
    });
  }
  const segments = requested.filter(file => file.endsWith('.ts'));
  expect(requested[0], 'the playlist comes first').toBe('index.m3u8');
  expect(segments[0]).toBe('6.ts');
  // Nothing from before the resume point, so ffmpeg never restarts behind the session.
  expect(segments.filter(file => Number.parseInt(file, 10) < 6)).toEqual([]);
  expect(fs.readFileSync(env.serverLog, 'utf8').slice(logBefore)).not.toContain('restarting ffmpeg');
  await page.goto('/');
});

for (const status of [403, 404]) {
  test(`a ${status} item refresh removes the player and its cached preview`, async ({page}) => {
    const item = await findItem(page.request, 'Tin Lighthouse');
    // Deliver a removal to the real event subscriber without deleting the shared fixture.
    await page.addInitScript(() => {
      const revoke = URL.revokeObjectURL.bind(URL);
      URL.revokeObjectURL = url => {
        revoke(url);
        window.dispatchEvent(new CustomEvent('fixture-preview-revoked', {detail: url}));
      };
      window.EventSource = class extends EventSource {
        constructor(url: string | URL, init?: EventSourceInit) {
          super(url, init);
          window.addEventListener('fixture-item-removed', event => this.dispatchEvent(
            new MessageEvent('library', {data: JSON.stringify({type: 'removed', item_id: (event as CustomEvent<string>).detail})}),
          ), {once: true});
        }
      };
    });
    await openAndPlay(page, item.id);
    const controls = page.getByRole('group', {name: 'Playback controls'});
    await expect.poll(() => video(page).evaluate((element: HTMLVideoElement) => element.readyState)).toBeGreaterThanOrEqual(2);
    await video(page).evaluate((element: HTMLVideoElement) => element.pause());
    const timeline = controls.locator('.astryx-slider-control').first();
    await timeline.scrollIntoViewIfNeeded();
    const track = await timeline.boundingBox();
    if (!track) throw new Error('Position slider has no visible track');
    await page.mouse.move(track.x + track.width / 2, track.y + track.height / 2);
    const frame = controls.locator('img');
    await expect.poll(() => frame.evaluateAll(images =>
      images.some(image => image instanceof HTMLImageElement && image.complete && image.naturalWidth > 0),
    )).toBe(true);
    const url = await frame.evaluate((image: HTMLImageElement) => image.currentSrc);
    expect(url).toMatch(/^blob:/);
    await page.evaluate(src => {
      document.documentElement.dataset.previewRevoked = 'false';
      window.addEventListener('fixture-preview-revoked', event => {
        if ((event as CustomEvent<string>).detail === src) {
          document.documentElement.dataset.previewRevoked = 'true';
        }
      });
    }, url);

    await page.route(`**/api/items/${item.id}`, route => route.fulfill({
      status, json: {error: {code: status === 403 ? 'forbidden' : 'not_found', message: 'Item unavailable.'}},
    }));
    const refresh = page.waitForResponse(response =>
      new URL(response.url()).pathname === `/api/items/${item.id}` && response.request().method() === 'GET',
    );
    await page.evaluate(id => window.dispatchEvent(new CustomEvent('fixture-item-removed', {detail: id})), item.id);
    expect((await refresh).status()).toBe(status);
    await expect(video(page)).toHaveCount(0);
    await expect(page.getByRole('heading', {
      level: 1, name: status === 403 ? 'This file could not be opened' : 'This file is not in your library',
    })).toBeAttached();
    await expect(page.getByRole('heading', {name: item.title, exact: true})).toHaveCount(0);
    await expect(page.locator('html')).toHaveAttribute('data-preview-revoked', 'true');
  });
}
