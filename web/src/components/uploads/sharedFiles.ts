/**
 * Files shared to PopcornStash from Android's share sheet.
 *
 * The service worker (public/sw.js) receives the share, keeps each file in
 * Cache Storage on this device with a note listing them, and opens
 * `/share?files=<id>`. This module reads them back for the share page, and
 * deletes each kept copy once its upload has finished or was cancelled (the
 * upload queue calls `releaseSharedCopy`), or the whole share on Cancel.
 * While a copy is kept, an upload of it that a reload cut off continues by
 * itself (`findSharedCopy`), for the person who started it only. Signing out
 * deletes that person's shares and any still unclaimed on the device.
 *
 * Every function here is safe to call where Cache Storage is missing (an
 * insecure origin) or fails: it then finds nothing and keeps nothing.
 */

/** Keep in step with public/sw.js. */
const SHARE_CACHE = 'popcornstash-shared-files-v1';
const SHARE_PREFIX = '/shared-files/';
const SHARE_MAX_AGE_MS = 7 * 24 * 3600 * 1000;
const LIST_NAME = 'share.json';
const SHARE_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export interface SharedFileRecord {
  /** Cache key of the kept copy (`/shared-files/<id>/<n>`). */
  key: string;
  name: string;
  type: string;
  size: number;
  lastModified: number;
}

interface ShareList {
  id: string;
  /** Absent until the share is first opened after sign-in. */
  userId?: string;
  savedAt: number;
  files: SharedFileRecord[];
}

export interface SharedFile {
  record: SharedFileRecord;
  file: File;
}

export interface Share {
  id: string;
  savedAt: number;
  /** The files still kept, in the order they were shared. */
  files: SharedFile[];
}

/** Files read back from a share, so the upload queue can tell them apart. */
const sharedCopies = new WeakMap<File, SharedFileRecord & {userId: string}>();
let shareUser: string | null = null;

/** The share page opens before the Downloads queue is restored. */
export function setShareUser(userId: string | null): void {
  shareUser = userId;
}

export function isShareId(value: string | null): value is string {
  return value !== null && SHARE_ID.test(value);
}

async function openCache(): Promise<Cache | null> {
  if (typeof caches === 'undefined') return null;
  try {
    if (!(await caches.has(SHARE_CACHE))) return null;
    return await caches.open(SHARE_CACHE);
  } catch {
    return null;
  }
}

function listKey(id: string): string {
  return `${SHARE_PREFIX}${id}/${LIST_NAME}`;
}

function shareIdOf(key: string): string | null {
  const id = key.slice(SHARE_PREFIX.length).split('/')[0] ?? '';
  return key.startsWith(SHARE_PREFIX) && isShareId(id) ? id : null;
}

function isRecord(value: unknown, id: string): value is SharedFileRecord {
  const record = value as SharedFileRecord;
  return (
    typeof value === 'object' &&
    value !== null &&
    typeof record.key === 'string' &&
    shareIdOf(record.key) === id &&
    /^(0|[1-9]\d*)$/.test(record.key.slice(`${SHARE_PREFIX}${id}/`.length)) &&
    typeof record.name === 'string' &&
    typeof record.type === 'string' &&
    typeof record.size === 'number' &&
    typeof record.lastModified === 'number'
  );
}

async function readList(cache: Cache, id: string): Promise<ShareList | null> {
  try {
    const response = await cache.match(listKey(id));
    if (!response) return null;
    const value = (await response.json()) as Partial<ShareList>;
    if (value.id !== id || typeof value.savedAt !== 'number' || !Array.isArray(value.files)) return null;
    if (value.userId !== undefined && typeof value.userId !== 'string') return null;
    return {id, userId: value.userId, savedAt: value.savedAt, files: value.files.filter(record => isRecord(record, id))};
  } catch {
    return null;
  }
}

/** `name|size|lastModified`, the upload queue's way of recognising a file. */
function fileKeyOfRecord(record: SharedFileRecord): string {
  return `${record.name}|${record.size}|${record.lastModified}`;
}

async function readFile(cache: Cache, record: SharedFileRecord, userId: string): Promise<File | null> {
  try {
    const response = await cache.match(record.key);
    if (!response) return null;
    const blob = await response.blob();
    if (blob.size !== record.size || shareUser !== userId) return null;
    const file = new File([blob], record.name, {type: record.type || blob.type, lastModified: record.lastModified});
    sharedCopies.set(file, {...record, userId});
    return file;
  } catch {
    return null;
  }
}

async function deleteShare(cache: Cache, id: string, requests?: readonly Request[]): Promise<void> {
  const prefix = `${SHARE_PREFIX}${id}/`;
  // Files first and the list last, so a list never points at nothing it once held.
  const files = (requests ?? await cache.keys()).filter(request => {
    const path = new URL(request.url).pathname;
    return path.startsWith(prefix) && !path.endsWith(`/${LIST_NAME}`);
  });
  await Promise.all(files.map(request => cache.delete(request)));
  await cache.delete(listKey(id));
}

/** Serialize first opens across tabs. Recovery must never claim an unowned share. */
async function claimShare(cache: Cache, id: string, userId: string): Promise<ShareList | null> {
  try {
    return await navigator.locks.request(listKey(id), async () => {
      const list = await readList(cache, id);
      if (!list || shareUser !== userId) return null;
      if (list.userId !== undefined) return list.userId === userId ? list : null;
      list.userId = userId;
      await cache.put(listKey(id), Response.json(list));
      return list;
    });
  } catch {
    return null;
  }
}

/** The files of a share that are still kept here, or null when none are left. */
export async function loadShare(id: string): Promise<Share | null> {
  const userId = shareUser;
  if (!userId || !isShareId(id)) return null;
  const cache = await openCache();
  if (!cache) return null;
  const list = await claimShare(cache, id, userId);
  if (!list || shareUser !== userId) return null;
  if (Date.now() - list.savedAt >= SHARE_MAX_AGE_MS) {
    await deleteShare(cache, id).catch(() => undefined);
    return null;
  }
  const files: SharedFile[] = [];
  for (const record of list.files) {
    const file = await readFile(cache, record, userId);
    if (shareUser !== userId) return null;
    if (file) files.push({record, file});
  }
  if (files.length === 0) return null;
  return {id, savedAt: list.savedAt, files};
}

/** Deletes everything kept for a share (Cancel on the share page). */
export async function discardShare(id: string): Promise<void> {
  const userId = shareUser;
  if (!userId || !isShareId(id)) return;
  const cache = await openCache();
  if (cache && (await readList(cache, id))?.userId === userId && shareUser === userId) {
    await deleteShare(cache, id).catch(() => undefined);
  }
}

/** The queue has already reset. Use the departing owner, even if another session has started. */
export function discardSharesForSignOut(userId: string | null): Promise<void> {
  return deleteMatchingShares(list => list !== null && (list.userId === undefined || list.userId === userId));
}

/** The kept copy behind a file read from a share, if it is one. */
export function sharedRecordOf(file: File) {
  return sharedCopies.get(file);
}

/**
 * Deletes one kept copy after its upload finished or was cancelled, and the
 * share's list once nothing in it is kept any more.
 */
export async function releaseSharedCopy(record: Pick<SharedFileRecord, 'key'>): Promise<void> {
  const userId = shareUser;
  const id = shareIdOf(record.key);
  if (!id || !userId) return;
  const cache = await openCache();
  if (!cache) return;
  try {
    const list = await readList(cache, id);
    if (list?.userId !== userId || !list.files.some(file => file.key === record.key)) return;
    await cache.delete(record.key);
    const left = await Promise.all(list.files.map(file => cache.match(file.key)));
    if (left.every(response => !response)) await cache.delete(listKey(id));
  } catch {
    // Old shares are deleted after a week in any case.
  }
}

/** Only the exact copy claimed by this user may supply bytes without another file pick. */
export async function findSharedCopy(key: string, userId: string, fileKey: string): Promise<File | null> {
  const id = shareIdOf(key);
  if (!id || shareUser !== userId) return null;
  const cache = await openCache();
  if (!cache) return null;
  const list = await readList(cache, id);
  if (list?.userId !== userId || shareUser !== userId || Date.now() - list.savedAt >= SHARE_MAX_AGE_MS) return null;
  const record = list.files.find(candidate => candidate.key === key);
  return record && fileKeyOfRecord(record) === fileKey ? readFile(cache, record, userId) : null;
}

/** Deletes shares that were never uploaded or cancelled within a week. */
export function deleteOldShares(): Promise<void> {
  return deleteMatchingShares(list => !list || Date.now() - list.savedAt >= SHARE_MAX_AGE_MS);
}

async function deleteMatchingShares(matches: (list: ShareList | null) => boolean): Promise<void> {
  const cache = await openCache();
  if (!cache) return;
  try {
    const requests = await cache.keys();
    await Promise.allSettled(requests.map(async request => {
      const path = new URL(request.url).pathname;
      const id = shareIdOf(path);
      if (!id || path !== listKey(id)) return;
      // A different tab may claim the share after enumeration. Read and delete under its claim lock.
      const discard = async () => {
        if (matches(await readList(cache, id))) await deleteShare(cache, id, requests);
      };
      if (typeof navigator === 'undefined' || !navigator.locks) await discard();
      else await navigator.locks.request(path, discard);
    }));
  } catch {
    // Tried again on the next visit.
  }
}
