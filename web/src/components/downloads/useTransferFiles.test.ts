import {afterEach, beforeEach, expect, it, vi} from 'vitest';
import {ApiError} from '../../api/client';
import * as api from '../../api/downloadFiles';
import {skipReviewedFile, watchTransferFiles} from './useTransferFiles';

class Visibility extends EventTarget {
  hidden = false;
  setHidden(value: boolean) {
    this.hidden = value;
    this.dispatchEvent(new Event('visibilitychange'));
  }
}

const snapshot: api.TransferFiles = {ready: true, review_required: false, files: []};
let visibility: Visibility;

beforeEach(() => {
  visibility = new Visibility();
  vi.stubGlobal('document', visibility);
  vi.useFakeTimers();
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

const target: api.TransferFile = {index: 5, path: 'test.bin', kind: 'other', size: 100, selected: true, complete: false, verified_bytes: 0};
const sibling = {...target, index: 8, path: 'other.bin'};

it('rechecks the selected file before Skip and accepts reordered rows and new progress', async () => {
  const read = vi.spyOn(api, 'getTransferFiles').mockResolvedValue({...snapshot, files: [sibling, {...target, verified_bytes: 80}]});
  const skip = vi.spyOn(api, 'skipTransferFile').mockResolvedValue(undefined);
  const {signal} = new AbortController();
  expect(await skipReviewedFile('test', target, signal)).toBe(true);
  expect(read).toHaveBeenCalledWith('test', expect.any(AbortSignal));
  expect(skip).toHaveBeenCalledExactlyOnceWith('test', target.index, signal);
});

it('requires verified incomplete bytes both when offering Skip and immediately before posting', async () => {
  const read = vi.spyOn(api, 'getTransferFiles');
  const skip = vi.spyOn(api, 'skipTransferFile').mockResolvedValue(undefined);
  const {signal} = new AbortController();
  for (const verified_bytes of [null, undefined, -1, 0.5, NaN, target.size, target.size + 1]) {
    const unknown = {...target, verified_bytes};
    read.mockResolvedValue({...snapshot, files: [target, sibling]});
    expect(await skipReviewedFile('test', unknown, signal)).toBe(false);
    read.mockResolvedValue({...snapshot, files: [unknown, sibling]});
    expect(await skipReviewedFile('test', target, signal)).toBe(false);
  }
  expect(skip).not.toHaveBeenCalled();
});

it('never posts Skip for a changed identity, completed file, last selection or stale manifest', async () => {
  const read = vi.spyOn(api, 'getTransferFiles');
  const skip = vi.spyOn(api, 'skipTransferFile').mockResolvedValue(undefined);
  const current = {...snapshot, files: [target, sibling]};
  const controller = new AbortController();
  for (const next of [
    ...[{index: 9}, {path: 'changed.bin'}, {size: 101}, {selected: false}, {complete: true}, {complete: undefined}]
      .map(change => ({...snapshot, files: [{...target, ...change}, sibling]})),
    {...snapshot, files: [target, {...sibling, selected: false}]},
    {...snapshot, files: [target, target, sibling]},
    {...current, ready: false}, {...current, review_required: true},
  ]) {
    read.mockResolvedValueOnce(next);
    expect(await skipReviewedFile('test', target, controller.signal)).toBe(false);
  }
  read.mockRejectedValueOnce(new Error('refresh failed'));
  await expect(skipReviewedFile('test', target, controller.signal)).rejects.toThrow('refresh failed');
  read.mockResolvedValue(current);
  visibility.setHidden(true);
  expect(await skipReviewedFile('test', target, controller.signal)).toBe(false);
  visibility.setHidden(false);
  const pending = skipReviewedFile('test', target, controller.signal);
  controller.abort();
  await expect(pending).rejects.toMatchObject({name: 'AbortError'});
  expect(skip).not.toHaveBeenCalled();
});

it('does no work while hidden, refreshes immediately on return, and cancels both timers on close', async () => {
  visibility.hidden = true;
  const read = vi.spyOn(api, 'getTransferFiles').mockResolvedValue(snapshot);
  const observer = {received: vi.fn(), stale: vi.fn(), failed: vi.fn()};
  const close = watchTransferFiles('test', observer);
  expect(read).not.toHaveBeenCalled();
  expect(vi.getTimerCount()).toBe(0);
  visibility.setHidden(false);
  visibility.setHidden(false);
  expect(read).toHaveBeenCalledTimes(1);
  await vi.advanceTimersByTimeAsync(0);
  expect(observer.received).toHaveBeenCalledWith(snapshot);

  visibility.setHidden(true);
  expect(vi.getTimerCount()).toBe(0);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(read).toHaveBeenCalledTimes(1);
  visibility.setHidden(false);
  expect(read).toHaveBeenCalledTimes(2);
  await vi.advanceTimersByTimeAsync(3000);
  expect(read).toHaveBeenCalledTimes(3);
  close();
  expect(vi.getTimerCount()).toBe(0);
  visibility.setHidden(true);
  visibility.setHidden(false);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(read).toHaveBeenCalledTimes(3);
});

it('aborts outstanding reads on hide and close and ignores their late results', async () => {
  const finishRead: Array<(value: api.TransferFiles) => void> = [];
  const read = vi.spyOn(api, 'getTransferFiles').mockImplementation(() =>
    new Promise(resolve => finishRead.push(resolve)));
  const observer = {received: vi.fn(), stale: vi.fn(), failed: vi.fn()};
  const close = watchTransferFiles('test', observer);
  const first = read.mock.calls[0]![1]!;
  visibility.setHidden(true);
  expect(first.aborted).toBe(true);
  expect(observer.stale).toHaveBeenCalledOnce();
  visibility.setHidden(false);
  const second = read.mock.calls[1]![1]!;
  expect(second.aborted).toBe(false);

  finishRead[0]!(snapshot);
  await vi.advanceTimersByTimeAsync(0);
  expect(observer.received).not.toHaveBeenCalled();
  expect(vi.getTimerCount()).toBe(1); // The second request still owns its deadline.
  close();
  expect(second.aborted).toBe(true);
  finishRead[1]!(snapshot);
  await vi.advanceTimersByTimeAsync(60_000);
  expect(observer.received).not.toHaveBeenCalled();
  expect(observer.failed).not.toHaveBeenCalled();
  expect(read).toHaveBeenCalledTimes(2);
});

it('expires old progress, recovers from a hung poll and ignores its late reply', async () => {
  let late!: (value: api.TransferFiles) => void;
  const read = vi.spyOn(api, 'getTransferFiles').mockResolvedValue(snapshot)
    .mockResolvedValueOnce(snapshot).mockImplementationOnce(() => new Promise<api.TransferFiles>(resolve => { late = resolve; }));
  const observer = {received: vi.fn(), stale: vi.fn(), failed: vi.fn()};
  const close = watchTransferFiles('test', observer);
  await vi.advanceTimersByTimeAsync(9000);
  expect(observer.stale).toHaveBeenCalledOnce();
  await vi.advanceTimersByTimeAsync(6000);
  expect(read.mock.calls[1]![1]!.aborted).toBe(true);
  expect(observer.failed).toHaveBeenCalledOnce();
  expect(observer.received).toHaveBeenCalledTimes(2);
  late({...snapshot, ready: false});
  await vi.advanceTimersByTimeAsync(0);
  expect(observer.received).toHaveBeenCalledTimes(2);
  close();
  expect(vi.getTimerCount()).toBe(0);
});

it('does not restart a rejected manifest on tab visibility changes', async () => {
  const read = vi.spyOn(api, 'getTransferFiles').mockRejectedValue(new ApiError('not_found', 'Gone', 404));
  const close = watchTransferFiles('test', {received: vi.fn(), stale: vi.fn(), failed: vi.fn()});
  await vi.advanceTimersByTimeAsync(0);
  visibility.setHidden(true);
  visibility.setHidden(false);
  await vi.advanceTimersByTimeAsync(30_000);
  expect(read).toHaveBeenCalledOnce();
  close();
});
