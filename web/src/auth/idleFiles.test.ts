import {afterEach, expect, it, vi} from 'vitest';
import {hasPendingShare, hasRememberedUpload} from './idleFiles';

afterEach(() => { vi.unstubAllGlobals(); });

it('counts only current, restorable uploads owned by the signed-in person', () => {
  const row = {
    userId: 'first', fileKey: 'fixture.bin|4|1', name: 'fixture.bin', size: 4, uploadId: 'part', savedAt: Date.now(),
  };
  let stored = JSON.stringify([row, {...row, userId: 'second', savedAt: Date.now() - 7 * 86_400_000}]);
  vi.stubGlobal('window', {localStorage: {getItem: () => stored}});
  expect(hasRememberedUpload('first')).toBe(true);
  expect(hasRememberedUpload('second')).toBe(false);
  stored = JSON.stringify([{userId: 'first'}]);
  expect(hasRememberedUpload('first')).toBe(false);
  stored = 'invalid';
  expect(hasRememberedUpload('first')).toBe(false);
});

it('ignores empty, released and expired shares without loading file contents', async () => {
  const prefix = '/shared-files/00000000-0000-4000-8000-000000000000/';
  const key = prefix + '0';
  const paths = new Set<string>();
  const list = {userId: undefined as string | undefined, savedAt: Date.now(), files: [{key}]};
  const match = vi.fn(() => Response.json(list));
  const cache = {keys: () => [...paths].map(path => ({url: 'https://example.test' + path})), match};
  vi.stubGlobal('caches', {has: () => true, open: () => cache});
  expect(await hasPendingShare('first')).toBe(false);
  paths.add(prefix + 'share.json');
  expect(await hasPendingShare('first')).toBe(false);
  paths.add(key);
  expect(await hasPendingShare('first')).toBe(true);
  list.userId = 'second';
  expect(await hasPendingShare('first')).toBe(false);
  expect(await hasPendingShare('second')).toBe(true);
  list.userId = 'first';
  list.savedAt -= 7 * 86_400_000;
  expect(await hasPendingShare('first')).toBe(false);
  expect(match.mock.calls.flat()).toEqual(Array(5).fill(prefix + 'share.json'));
});
