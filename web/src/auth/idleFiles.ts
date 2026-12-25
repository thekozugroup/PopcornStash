import {isShareId} from '../components/uploads/sharedFiles';

// Read-only mirrors of uploadQueue and sharedFiles. Restoring the queue here
// would start transfers. The lock only needs to know whether it clears work.
const MAX_AGE = 7 * 24 * 3600 * 1000;
const SHARE_CACHE = 'popcornstash-shared-files-v1';

export function hasRememberedUpload(userId: string): boolean {
  try {
    const records: unknown = JSON.parse(window.localStorage.getItem('popcornstash.uploads.v1') ?? '[]');
    return Array.isArray(records) && records.some(row =>
      row?.userId === userId && typeof row.fileKey === 'string' && typeof row.uploadId === 'string' &&
      typeof row.name === 'string' && typeof row.size === 'number' &&
      (row.libraryId === undefined || typeof row.libraryId === 'string') &&
      typeof row.savedAt === 'number' && Date.now() - row.savedAt < MAX_AGE);
  } catch {
    return false;
  }
}

/** A cache can outlive its last share. Check the manifest and remaining keys, never the file bodies. */
export async function hasPendingShare(userId: string): Promise<boolean> {
  try {
    if (typeof caches === 'undefined' || !(await caches.has(SHARE_CACHE))) return false;
    const cache = await caches.open(SHARE_CACHE);
    const paths = new Set((await cache.keys()).map(request => new URL(request.url).pathname));
    for (const path of paths) {
      const id = /^\/shared-files\/([^/]+)\/share\.json$/.exec(path)?.[1];
      if (!id || !isShareId(id)) continue;
      const list = await (await cache.match(path))?.json();
      if (list?.userId !== undefined && list.userId !== userId) continue;
      if (typeof list?.savedAt !== 'number' || Date.now() - list.savedAt >= MAX_AGE) continue;
      if (Array.isArray(list.files) && list.files.some((file: {key?: string}) =>
        typeof file?.key === 'string' && file.key.startsWith(`/shared-files/${id}/`) &&
        file.key !== path && paths.has(file.key))) return true;
    }
  } catch {
    // Storage may be unavailable or cleared by another tab.
  }
  return false;
}
