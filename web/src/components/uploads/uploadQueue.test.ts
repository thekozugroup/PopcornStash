import {afterEach, expect, it, vi} from 'vitest';
import {uploads} from '../../api/client';
import {ResumableUpload} from '../../api/upload';
import * as shares from './sharedFiles';
import {
  addFiles, clearUploadsForSignOut, fileKeyOf, onAlreadyComplete, onUploaded, restoreInterrupted, setUploadUser,
} from './uploadQueue';

afterEach(() => {
  setUploadUser(null);
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it('binds new uploads to the queue owner and drops waiting files and stale picks on session change', async () => {
  vi.stubGlobal('window', new EventTarget());
  const create = vi.spyOn(uploads, 'create').mockImplementation((_body, signal) =>
    new Promise<never>((_resolve, reject) => signal?.addEventListener('abort', () => reject(new Error('stopped')))));
  const files = ['a', 'b', 'c'].map(name => new File(['test'], name));
  setUploadUser('first');
  expect(addFiles(files, 'first').started).toBe(3);
  expect(create.mock.calls.map(([body]) => body.expected_user_id)).toEqual(['first', 'first']);
  setUploadUser(null);
  expect(create.mock.calls.every(([, signal]) => signal?.aborted)).toBe(true);
  setUploadUser('second');
  expect(addFiles(files, 'first').started).toBe(0);
  await Promise.allSettled(create.mock.results.map(result => result.value));
  expect(create).toHaveBeenCalledTimes(2);
});

function stubStorage(records: unknown[]) {
  let stored = JSON.stringify(records);
  const localStorage = {
    getItem: () => stored,
    setItem: (_key: string, value: string) => { stored = value; },
    removeItem: () => { stored = '[]'; },
  };
  vi.stubGlobal('window', Object.assign(new EventTarget(), {localStorage}));
  return () => JSON.parse(stored);
}

const id = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const prefix = `/shared-files/${id}/`;
const metadata = {name: 'fixture.bin', size: 4, type: 'text/plain', lastModified: 1000};
const original = {
  userId: 'first', fileKey: 'fixture.bin|4|1000', name: metadata.name, size: 4, uploadId: 'original', savedAt: Date.now(),
};

function stubShare(userId?: string) {
  const data = new Map<string, Response>();
  function seed(id: string, userId?: string, savedAt = Date.now()) {
    const prefix = `/shared-files/${id}/`;
    const files = [0, 1].map(index => ({...metadata, key: prefix + index}));
    data.set(prefix + 'share.json', Response.json({id, savedAt, userId, files}));
    data.set(prefix + '0', new Response('AAAA'));
    data.set(prefix + '1', new Response('BBBB'));
    return prefix;
  }
  seed(id, userId);
  const cache = {
    keys: vi.fn(async () => [...data.keys()].map(key => new Request('https://example.test' + key))),
    match: vi.fn(async (key: string) => data.get(key)?.clone()),
    put: async (key: string, value: Response) => { data.set(key, value); },
    delete: async (key: string | Request) => data.delete(typeof key === 'string' ? key : new URL(key.url).pathname),
  };
  const request = vi.fn((_key: string, work: () => Promise<unknown>) => work());
  vi.stubGlobal('caches', {has: async () => true, open: async () => cache});
  vi.stubGlobal('navigator', {locks: {request}});
  return {...cache, seed, request, paths: () => [...data.keys()]};
}

it.each([
  {reason: 'legacy upload', sharedKey: undefined, userId: 'second'},
  {reason: 'foreign share', sharedKey: prefix + '0', userId: 'second'},
  {reason: 'unclaimed share', sharedKey: prefix + '0', userId: undefined},
  {reason: 'missing copy', sharedKey: prefix + '2', userId: 'first'},
])('keeps a $reason interrupted without reading matching cached bytes', async ({sharedKey, userId}) => {
  const cache = stubShare(userId);
  const stored = stubStorage([{...original, sharedKey}]);
  const read = vi.spyOn(uploads, 'status').mockResolvedValue({
    id: original.uploadId, filename: metadata.name, size: 4, received: 2, state: 'receiving',
  });
  const start = vi.spyOn(ResumableUpload.prototype, 'start').mockRejectedValue(new Error('unexpected transfer'));
  setUploadUser('first');
  restoreInterrupted('first');
  await expect.poll(() => read.mock.calls.length).toBe(1);
  expect(start).not.toHaveBeenCalled();
  expect(cache.keys).not.toHaveBeenCalled();
  expect(cache.match.mock.calls.flat()).toEqual(sharedKey ? [prefix + 'share.json'] : []);
  expect(stored()).toEqual([{...original, sharedKey}]);
  expect(addFiles([new File(['CCCC'], metadata.name, metadata)], 'first').resumed).toBe(1);
  expect(stored()).toMatchObject([{uploadId: original.uploadId}]);
  expect(stored()[0]).not.toHaveProperty('sharedKey');
});

function captureTransfers() {
  const sent = new Map<string | null, string>();
  vi.spyOn(ResumableUpload.prototype, 'start').mockImplementation(async function (this: ResumableUpload) {
    sent.set(this.id, await this.file.text());
    return null;
  });
  return sent;
}

it('clears only departing and unclaimed shares on sign-out and resumes the other person’s upload', async () => {
  const cache = stubShare('second');
  const departing = cache.seed('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb', 'first');
  cache.seed('cccccccc-cccc-4ccc-8ccc-cccccccccccc');
  const other = {...original, userId: 'second', uploadId: 'other', sharedKey: prefix + '1'};
  const stored = stubStorage([{...original, sharedKey: departing + '0'}, other]);
  const cancel = vi.spyOn(uploads, 'cancel').mockResolvedValue(undefined);
  const sent = captureTransfers();
  setUploadUser('second');
  setUploadUser('first');
  expect(stored()).toHaveLength(2);
  expect(cancel).not.toHaveBeenCalled();
  await clearUploadsForSignOut();
  expect(cancel.mock.calls).toEqual([[original.uploadId]]);
  expect(stored()).toEqual([other]);
  expect(cache.paths()).toEqual([prefix + 'share.json', prefix + '0', prefix + '1']);
  setUploadUser('second');
  restoreInterrupted('second');
  await expect.poll(stored).toEqual([]);
  expect(sent).toEqual(new Map([['other', 'BBBB']]));
  await expect.poll(cache.paths).toEqual([prefix + 'share.json', prefix + '0']);
});

it('keeps a share claimed by another tab while sign-out waits for its lock', async () => {
  const cache = stubShare();
  stubStorage([]);
  setUploadUser('first');
  cache.request.mockImplementationOnce(async (_key, discard) => {
    setUploadUser('second');
    await shares.loadShare(id);
    return discard();
  });
  await clearUploadsForSignOut();
  expect(cache.request.mock.calls.map(([key]) => key)).toEqual([prefix + 'share.json', prefix + 'share.json']);
  const file = await shares.findSharedCopy(prefix + '0', 'second', original.fileKey);
  expect(await file?.text()).toBe('AAAA');
});

it('removes expired shares and the last released copy without recreating a missing cache', async () => {
  const cache = stubShare('first');
  cache.seed('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb', 'second', Date.now() - 7 * 86_400_000);
  stubStorage([]);
  setUploadUser('first');
  await shares.deleteOldShares();
  expect(cache.paths()).toEqual([prefix + 'share.json', prefix + '0', prefix + '1']);
  await shares.releaseSharedCopy({key: prefix + '0'});
  await shares.releaseSharedCopy({key: prefix + '1'});
  expect(cache.paths()).toEqual([]);
  const open = vi.fn();
  vi.stubGlobal('caches', {has: async () => false, open});
  await clearUploadsForSignOut();
  expect(open).not.toHaveBeenCalled();
});

it('keeps a manual pick separate while an identical-looking retained file is loading', async () => {
  stubShare('first');
  const stored = stubStorage([{...original, sharedKey: prefix + '0'}]);
  const sent = captureTransfers();
  setUploadUser('first');
  restoreInterrupted('first');
  expect(addFiles([new File(['CCCC'], metadata.name, metadata)], 'first').started).toBe(1);
  await expect.poll(stored).toEqual([]);
  expect(sent).toEqual(new Map([[null, 'CCCC'], [original.uploadId, 'AAAA']]));
});

it('resumes each colliding share from its own bytes and rejects stale handoffs after switching users', async () => {
  const cache = stubShare();
  const stored = stubStorage([]);
  setUploadUser('first');
  const files = (await shares.loadShare(id))?.files.map(item => item.file) ?? [];
  const create = vi.spyOn(uploads, 'create');
  for (const key of ['one', 'two']) create.mockResolvedValueOnce({id: key, chunk_size: 4, received: 0});
  vi.stubGlobal('XMLHttpRequest', class {
    upload = {};
    status = 400;
    onload!: () => void;
    setRequestHeader = vi.fn();
    open = vi.fn();
    send() { this.onload(); }
  });
  expect(addFiles(files, 'first', 'chosen').started).toBe(2);
  await expect.poll(stored).toMatchObject([
    {sharedKey: prefix + '0', uploadId: 'one', libraryId: 'chosen'},
    {sharedKey: prefix + '1', uploadId: 'two', libraryId: 'chosen'},
  ]);
  setUploadUser('second');
  await expect(shares.loadShare(id)).resolves.toBeNull();
  expect(addFiles(files, 'second').started).toBe(0);
  await shares.discardShare(id);
  setUploadUser('first');
  const resumed = captureTransfers();
  restoreInterrupted('first');
  await expect.poll(stored).toEqual([]);
  expect(resumed).toEqual(new Map([['one', 'AAAA'], ['two', 'BBBB']]));
  expect(cache.keys).not.toHaveBeenCalled();
  expect(create).toHaveBeenCalledTimes(2);
});

it.each([
  {shared: false, state: 'complete'},
  {shared: true, state: 'complete'},
  {shared: true, state: 'cancelled'},
] as const)('releases only the current user’s $state restore (shared copy: $shared)', async ({shared, state}) => {
  const file = new File(['test'], 'fixture.bin', {lastModified: 1000});
  const record = {
    userId: 'first', fileKey: fileKeyOf(file), name: file.name, size: file.size, uploadId: 'original', savedAt: Date.now(),
    sharedKey: shared ? prefix + '0' : undefined,
  };
  const other = {...record, userId: 'second', uploadId: 'other'};
  const stored = stubStorage([record, other]);
  vi.spyOn(shares, 'findSharedCopy').mockResolvedValue(shared ? file : null);
  vi.spyOn(shares, 'sharedRecordOf').mockReturnValue({
    key: prefix + '0', userId: 'first', name: file.name, size: file.size, type: file.type, lastModified: file.lastModified,
  });
  const release = vi.spyOn(shares, 'releaseSharedCopy').mockResolvedValue(undefined);
  const read = vi.spyOn(uploads, 'status').mockResolvedValue({
    id: 'original', filename: 'server.bin', size: 4, received: state === 'complete' ? 4 : 0, state,
  });
  const create = vi.spyOn(uploads, 'create').mockRejectedValue(new Error('unexpected upload'));
  const uploaded = vi.fn();
  const recovered = vi.fn();
  const unsubscribe = onUploaded(uploaded);
  const stop = onAlreadyComplete(recovered);
  try {
    setUploadUser('first');
    restoreInterrupted('first');
    await expect.poll(stored).toEqual([other]);
    expect(recovered).toHaveBeenCalledTimes(state === 'complete' ? 1 : 0);
    expect(read.mock.calls.map(([id]) => id)).toEqual(['original']);
    expect(create).not.toHaveBeenCalled();
    expect(uploaded).not.toHaveBeenCalled();
    expect(release).toHaveBeenCalledTimes(shared ? 1 : 0);
  } finally {
    unsubscribe();
    stop();
  }
});
