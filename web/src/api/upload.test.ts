import {afterEach, expect, it, vi} from 'vitest';
import {uploads} from './client';
import {ResumableUpload} from './upload';

const file = new File(['part'], 'fixture.bin');
const complete = {id: 'session', filename: 'renamed.bin', size: 4, received: 4, state: 'complete'};
const resume = () => new ResumableUpload(file, {resumeId: complete.id});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it.each(['lost', 'inconsistent', 'legacy ID'])('checks a %s completion reply by upload id without replaying it or inventing a download', async reply => {
  vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
  const fetcher = vi.fn<typeof fetch>()
    .mockResolvedValueOnce(Response.json({...complete, state: 'receiving'}));
  if (reply === 'lost') fetcher.mockRejectedValueOnce(new TypeError('connection lost'));
  else fetcher.mockResolvedValueOnce(Response.json({
    id: reply === 'legacy ID' ? 'other' : complete.id, kind: 'upload', state: 'sorted',
    done_bytes: reply === 'legacy ID' ? 4 : 2, total_bytes: 4,
  }));
  fetcher.mockResolvedValueOnce(Response.json(complete));
  vi.stubGlobal('fetch', fetcher);
  await expect(resume().start()).resolves.toBeNull();
  expect(fetcher.mock.calls.map(([url, init]) => [init?.method, url])).toEqual([
    ['GET', '/api/uploads/session'],
    ['POST', '/api/uploads/session/complete'],
    ['GET', '/api/uploads/session'],
  ]);
});

it('rejects a short byte count after losing the completion reply and keeps the same session', async () => {
  vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
  const fetcher = vi.fn<typeof fetch>()
    .mockResolvedValueOnce(Response.json({...complete, state: 'receiving'}))
    .mockRejectedValueOnce(new TypeError('connection lost'))
    .mockResolvedValueOnce(Response.json({...complete, received: 2}))
    .mockResolvedValueOnce(Response.json(complete));
  vi.stubGlobal('fetch', fetcher);
  const upload = resume();
  await expect(upload.start()).rejects.toThrow(/verify/);
  await expect(upload.start()).resolves.toBeNull();
  expect(fetcher.mock.calls.map(([, init]) => init?.method)).toEqual(['GET', 'POST', 'GET', 'GET']);
});

it.each([{id: 'other'}, {done_bytes: 2}, {total_bytes: 10}, {total_bytes: null}, {done_bytes: undefined}, {kind: 'http'}, {state: 'queued'}])(
  'keeps the session when a successful completion has inconsistent fields %j', async change => {
    vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
    const receiving = {...complete, state: 'receiving'};
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(receiving))
      .mockResolvedValueOnce(Response.json({id: complete.id, kind: 'upload', state: 'sorting', done_bytes: 4, total_bytes: 4, ...change}))
      .mockResolvedValueOnce(Response.json(receiving))
      .mockResolvedValueOnce(Response.json(complete));
    vi.stubGlobal('fetch', fetcher);
    const upload = resume();
    await expect(upload.start()).rejects.toThrow(/confirm/);
    await expect(upload.start()).resolves.toBeNull();
    expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
      '/api/uploads/session', '/api/uploads/session/complete', '/api/uploads/session', '/api/uploads/session',
    ]);
  },
);

function chunkReplies(replies: {status: number; body: unknown}[]) {
  const calls: string[] = [];
  vi.stubGlobal('XMLHttpRequest', class {
    upload = {};
    responseText = '';
    status = 0;
    onload!: () => void;
    setRequestHeader = vi.fn();
    open(_method: string, url: string) { calls.push(url); }
    send() {
      const reply = replies.shift() ?? {status: 403, body: {}};
      this.status = reply.status;
      this.responseText = JSON.stringify(reply.body);
      this.onload();
    }
  });
  return calls;
}

const stalled = {error: {code: 'bad_request', message: 'The upload stalled.'}, received: 1};
const partial = {...complete, state: 'receiving' as const, received: 0};

it('uses GET instead of the stalled PUT hint and finishes only the missing bytes', async () => {
  const verify = vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
  const calls = chunkReplies([{status: 400, body: stalled}, {status: 200, body: {received: 4}}]);
  const status = vi.spyOn(uploads, 'status').mockResolvedValueOnce(partial)
    .mockResolvedValueOnce({...partial, received: 2});
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json({
    id: complete.id, kind: 'upload', state: 'sorting', done_bytes: 4, total_bytes: 4,
  }));
  vi.stubGlobal('fetch', fetcher);
  await expect(resume().start()).resolves.toMatchObject({id: complete.id});
  expect(verify).toHaveBeenCalledWith('session', expect.objectContaining({offset: 0, received: 2}), expect.any(AbortSignal));
  expect(status).toHaveBeenCalledTimes(2);
  expect(calls).toEqual(['/api/uploads/session?offset=0', '/api/uploads/session?offset=2']);
});

it.each([
  {...stalled, received: 5}, {...stalled, received: -1}, {...stalled, received: '1'},
  {...stalled, received: 1.5}, {...stalled, error: {...stalled.error, field: 'filename'}},
  {...stalled, error: {...stalled.error, code: 'conflict'}},
])('rejects invalid stalled-chunk evidence %j without retrying', async body => {
  const calls = chunkReplies([{status: 400, body}]);
  const status = vi.spyOn(uploads, 'status').mockResolvedValue(partial);
  await expect(resume().start()).rejects.toMatchObject({status: 400});
  expect(calls).toHaveLength(1);
  expect(status).toHaveBeenCalledTimes(1);
});

it.each(['conflict', 'stalled'])('rejects another tab’s unverified suffix on %s before appending or completing', async reason => {
  const calls = chunkReplies([{status: reason === 'conflict' ? 409 : 400, body: stalled}]);
  vi.spyOn(uploads, 'status').mockResolvedValueOnce(partial).mockResolvedValue({...partial, received: 4});
  const verify = vi.spyOn(uploads, 'verify').mockResolvedValue({matches: false});
  const finish = vi.spyOn(uploads, 'complete');
  const upload = resume();
  await expect(upload.start()).rejects.toThrow(/contents differ/);
  await expect(upload.start()).rejects.toThrow(/contents differ/);
  expect(verify).toHaveBeenCalledTimes(2);
  expect(finish).not.toHaveBeenCalled();
  expect(calls).toEqual(['/api/uploads/session?offset=0']);
});

it('checks only new bytes added by a second tab while the first tab was stopped', async () => {
  const calls = chunkReplies([{status: 403, body: {}}]);
  vi.spyOn(uploads, 'status').mockResolvedValueOnce({...partial, received: 1}).mockResolvedValue({...partial, received: 3});
  const verify = vi.spyOn(uploads, 'verify').mockResolvedValueOnce({matches: true}).mockResolvedValueOnce({matches: false});
  const upload = resume();
  await expect(upload.start()).rejects.toMatchObject({status: 403});
  await expect(upload.start()).rejects.toThrow(/contents differ/);
  expect(verify.mock.calls.map(([, check]) => [check.offset, check.received])).toEqual([[0, 1], [1, 3]]);
  expect(calls).toEqual(['/api/uploads/session?offset=1']);
});

it('holds the original receipt until publication succeeds, even when every byte has arrived', async () => {
  const read = vi.spyOn(uploads, 'status').mockResolvedValueOnce({...complete, state: 'publishing'})
    .mockResolvedValueOnce({...complete, state: 'complete'});
  const finish = vi.spyOn(uploads, 'complete');
  const create = vi.spyOn(uploads, 'create');
  const phases: string[] = [];
  const upload = new ResumableUpload(file, {resumeId: complete.id, onProgress: p => phases.push(p.phase)});
  await expect(upload.start()).rejects.toThrow(/server will retry/);
  expect(phases).not.toContain('done');
  await expect(upload.start()).resolves.toBeNull();
  expect(read).toHaveBeenCalledTimes(2);
  expect(finish).not.toHaveBeenCalled();
  expect(create).not.toHaveBeenCalled();
});

it('bounds stalled attempts when no bytes arrive', async () => {
  vi.useFakeTimers();
  try {
    const calls = chunkReplies(Array(3).fill({status: 400, body: stalled}));
    const status = vi.spyOn(uploads, 'status').mockResolvedValue(partial);
    const upload = new ResumableUpload(file, {resumeId: complete.id, retries: 2});
    const rejection = expect(upload.start()).rejects.toMatchObject({status: 400});
    await vi.runAllTimersAsync();
    await rejection;
    expect(calls).toHaveLength(3);
    expect(status).toHaveBeenCalledTimes(3);
  } finally {
    vi.useRealTimers();
  }
});

it('checks every byte before appending a reselected file, including a short final chunk', async () => {
  const size = 16 * 1024 * 1024 + 3;
  const large = new File([new Uint8Array(size)], 'fixture.bin');
  const calls = chunkReplies([]);
  vi.spyOn(uploads, 'status').mockResolvedValue({...partial, size, received: size - 1});
  const compare = vi.spyOn(uploads, 'verify').mockResolvedValueOnce({matches: true}).mockResolvedValueOnce({matches: false});
  const upload = new ResumableUpload(large, {resumeId: complete.id, reselected: true});
  await expect(upload.start()).rejects.toThrow(/original file/);
  expect(compare.mock.calls.map(([, request]) => request.offset)).toEqual([0, size - 3]);
  expect(compare.mock.calls[1]?.[1]).toMatchObject({
    sha256: '96a296d224f285c67bee93c30f8a309157f0daa35dc5b87e410b78630a09cfc7', received: size - 1,
  });
  expect(calls).toEqual([]);
});

it('does not restart after a lost completion reply followed by an expired receipt', async () => {
  vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json({...complete, state: 'receiving'}))
    .mockRejectedValueOnce(new TypeError('offline')).mockResolvedValue(new Response(null, {status: 404}));
  vi.stubGlobal('fetch', fetcher);
  const upload = resume();
  await expect(upload.start()).rejects.toMatchObject({code: 'network'});
  await expect(upload.start()).rejects.toThrow(/receipt missing/);
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
    '/api/uploads/session', '/api/uploads/session/complete', '/api/uploads/session', '/api/uploads/session',
  ]);
});

/** Finite responses so even a broken retry loop fails promptly. */
function conflictingChunks(count = 1) {
  const urls: string[] = [];
  vi.stubGlobal('XMLHttpRequest', class {
    upload = {};
    responseText = '{"received":0}';
    status = 409;
    onload!: () => void;
    setRequestHeader = vi.fn();
    open(_method: string, url: string) { urls.push(url); }
    send() {
      if (urls.length > count) this.status = 400;
      this.onload();
    }
  });
  return urls;
}

it('stops on an unchanged 409 offset instead of resending the same bytes', async () => {
  const chunks = conflictingChunks();
  const read = vi.spyOn(uploads, 'status').mockResolvedValue({...complete, state: 'receiving', received: 0});
  await expect(resume().start()).rejects.toMatchObject({status: 409});
  expect(read).toHaveBeenCalledTimes(2);
  expect(chunks).toEqual(['/api/uploads/session?offset=0']);
});

it('uses verified offsets and bounds repeated conflicts even when offsets alternate', async () => {
  const chunks = conflictingChunks(3);
  vi.spyOn(uploads, 'verify').mockResolvedValue({matches: true});
  const receiving = {...complete, state: 'receiving' as const, received: 0};
  vi.spyOn(uploads, 'status').mockResolvedValueOnce(receiving)
    .mockResolvedValueOnce({...receiving, received: 2}).mockResolvedValueOnce(receiving);
  const upload = new ResumableUpload(file, {resumeId: complete.id, retries: 2});
  await expect(upload.start()).rejects.toMatchObject({status: 409});
  expect(chunks.map(url => url.split('=').pop())).toEqual(['0', '2', '0']);
});

it.each([false, true])('never replaces an externally cancelled session (during PUT: %s)', async duringPut => {
  const chunks = conflictingChunks();
  const read = vi.spyOn(uploads, 'status');
  if (duringPut) read.mockResolvedValueOnce({...complete, state: 'receiving', received: 0});
  read.mockResolvedValueOnce({...complete, state: 'cancelled', received: 0});
  const create = vi.spyOn(uploads, 'create').mockRejectedValue(new Error('unexpected restart'));
  const upload = resume();
  await expect(upload.start()).rejects.toMatchObject({code: 'aborted'});
  await expect(upload.start()).rejects.toMatchObject({code: 'aborted'});
  expect(chunks).toHaveLength(duringPut ? 1 : 0);
  expect(create).not.toHaveBeenCalled();
});

it.each([0, 401, 403, 429, 503])('keeps the resume id after status failure %i and rechecks on retry', async status => {
  const fetcher = vi.fn<typeof fetch>();
  if (status) fetcher.mockResolvedValueOnce(new Response(null, {status}));
  else fetcher.mockRejectedValueOnce(new TypeError('offline'));
  fetcher.mockResolvedValueOnce(Response.json(complete));
  vi.stubGlobal('fetch', fetcher);
  const upload = resume();
  await expect(upload.start()).rejects.toMatchObject({status});
  await expect(upload.start()).resolves.toBeNull();
  expect(fetcher.mock.calls.map(([url, init]) => [init?.method, url])).toEqual([
    ['GET', '/api/uploads/session'], ['GET', '/api/uploads/session'],
  ]);
});

it.each([{id: 'other'}, {size: 5}, {state: 'completed'}])('rejects unverified completion %j without starting over', async change => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json({...complete, ...change}));
  vi.stubGlobal('fetch', fetcher);
  await expect(resume().start()).rejects.toThrow(/verify/);
  expect(fetcher).toHaveBeenCalledTimes(1);
});

it.each([{done_bytes: undefined}, {total_bytes: undefined}, {done_bytes: '0'}, {total_bytes: null}])(
  'requires explicit numeric byte counts for empty files %j', async change => {
    const empty = new File([], 'empty.bin');
    const fetcher = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json({id: 'zero', chunk_size: 1024, received: 0}))
      .mockResolvedValueOnce(Response.json({
        id: 'zero', kind: 'upload', state: 'completed', done_bytes: 0, total_bytes: 0, ...change,
      }))
      .mockResolvedValueOnce(Response.json({id: 'zero', state: 'receiving', size: 0, received: 0}));
    vi.stubGlobal('fetch', fetcher);
    const upload = new ResumableUpload(empty);
    await expect(upload.start()).rejects.toThrow(/confirm/);
    expect(upload.id).toBe('zero');
    expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
      '/api/uploads', '/api/uploads/zero/complete', '/api/uploads/zero',
    ]);
  },
);

it.each(['   ', 41])('refuses a malformed new upload ID %j before sending the file', async id => {
  const fetcher = vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json({id, chunk_size: 1024, received: 0}));
  const calls = chunkReplies([]);
  vi.stubGlobal('fetch', fetcher);
  const upload = new ResumableUpload(file);
  await expect(upload.start()).rejects.toThrow(/confirm a new upload/);
  expect(upload.id).toBeNull();
  expect(calls).toEqual([]);
  expect(fetcher).toHaveBeenCalledTimes(1);
});

it.each([404, 410])('allows a replacement for a missing session (%i)', async status => {
  const fetcher = vi.fn<typeof fetch>()
    .mockResolvedValueOnce(new Response(null, {status}))
    .mockResolvedValueOnce(Response.json({id: 'replacement', chunk_size: 16777216, received: 0}))
    .mockResolvedValueOnce(Response.json({id: 'replacement', kind: 'upload', state: 'sorting', done_bytes: 0, total_bytes: 0}));
  vi.stubGlobal('fetch', fetcher);
  const empty = new File([], 'empty.bin');
  const upload = new ResumableUpload(empty, {resumeId: 'expired', expectedUserId: 'first'});
  await expect(upload.start()).resolves.toMatchObject({id: 'replacement'});
  expect(JSON.parse(String(fetcher.mock.calls[1]?.[1]?.body))).toMatchObject({expected_user_id: 'first'});
  expect(fetcher.mock.calls.map(([url]) => url)).toEqual([
    '/api/uploads/expired', '/api/uploads', '/api/uploads/replacement/complete',
  ]);
});

it('checks legacy 204 cancellation for a completed session and treats a failed check as uncertain', async () => {
  const fetcher = vi.fn<typeof fetch>()
    .mockResolvedValueOnce(new Response(null, {status: 204}))
    .mockResolvedValueOnce(Response.json(complete))
    .mockResolvedValueOnce(new Response(null, {status: 204}))
    .mockResolvedValueOnce(new Response(null, {status: 503}));
  vi.stubGlobal('fetch', fetcher);
  await expect(resume().cancel()).resolves.toBe('complete');
  await expect(resume().cancel()).resolves.toBe('unconfirmed');
  expect(fetcher.mock.calls.map(([, init]) => init?.method)).toEqual(['DELETE', 'GET', 'DELETE', 'GET']);
});

it('waits for an in-flight creation before cancelling and never sends bytes under another user', async () => {
  const created = {id: 'new', chunk_size: 16777216, received: 0};
  vi.spyOn(uploads, 'create').mockResolvedValue(created);
  const cancel = vi.spyOn(uploads, 'cancel').mockResolvedValue(undefined);
  let current = true;
  const upload = new ResumableUpload(file, {isCurrent: () => current});
  const sending = upload.start();
  const stopping = upload.cancel();
  current = false;
  await expect(stopping).resolves.toBe('unconfirmed');
  await expect(sending).rejects.toMatchObject({code: 'aborted'});
  expect(cancel).not.toHaveBeenCalled();
});
