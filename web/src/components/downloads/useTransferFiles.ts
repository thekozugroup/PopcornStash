import {useCallback, useLayoutEffect, useState} from 'react';
import {ApiError} from '../../api/client';
import {getTransferFiles, skipTransferFile, type TransferFile, type TransferFiles} from '../../api/downloadFiles';
import {errorMessage} from '../../lib/errors';
import {canSkipFile} from './transferFiles';

interface ManifestObserver {
  received: (next: TransferFiles) => void;
  failed: (cause: unknown) => void;
  stale: () => void;
}

/** The preflight and the subsequent write each get their own deadline. */
export async function checkTransferFiles(id: string, signal: AbortSignal) {
  const check = AbortSignal.any([signal, AbortSignal.timeout(9000)]);
  const latest = await getTransferFiles(id, check);
  check.throwIfAborted();
  return latest;
}

/** Skip posts only an index. Recheck its identity and eligibility immediately before sending it. */
export async function skipReviewedFile(id: string, reviewed: TransferFile, signal: AbortSignal) {
  if (!canSkipFile(reviewed)) return false;
  const latest = await checkTransferFiles(id, signal);
  if (document.hidden || !latest.ready || latest.review_required !== false) return false;
  const rows = latest.files.filter(file => file.index === reviewed.index);
  const file = rows[0];
  if (rows.length !== 1 || !file || file.path !== reviewed.path || file.size !== reviewed.size ||
      !canSkipFile(file) || !latest.files.some(other => other.index !== file.index && other.selected)) {
    return false;
  }
  await skipTransferFile(id, file.index, signal);
  return true;
}

/** One request at a time. An expired request cannot revive a stale dialog. */
export function watchTransferFiles(id: string, observer: ManifestObserver) {
  let active: AbortController | null = null;
  let poll: ReturnType<typeof setTimeout>;
  let expiry: ReturnType<typeof setTimeout>;
  let deadline: ReturnType<typeof setTimeout>;
  let stopped = false;

  async function load() {
    if (stopped || document.hidden) return;
    const controller = new AbortController();
    active = controller;
    const {signal} = controller;
    deadline = setTimeout(() => {
      controller.abort();
      observer.failed(new Error('File refresh timed out'));
      poll = setTimeout(load, 3000);
    }, 9000);
    try {
      const next = await getTransferFiles(id, signal);
      if (signal.aborted || document.hidden) return;
      clearTimeout(deadline);
      clearTimeout(expiry);
      observer.received(next);
      // A hung refresh must expire the previous progress snapshot.
      expiry = setTimeout(observer.stale, 9000);
    } catch (cause) {
      if (signal.aborted || document.hidden) return;
      clearTimeout(deadline);
      observer.failed(cause);
      if (cause instanceof ApiError && [401, 403, 404].includes(cause.status)) {
        stopped = true;
        stop();
        return;
      }
    }
    poll = setTimeout(load, 3000);
  }

  function stop() {
    active?.abort();
    active = null;
    clearTimeout(poll);
    clearTimeout(expiry);
    clearTimeout(deadline);
  }

  function syncVisibility() {
    if (stopped) return;
    if (document.hidden) {
      stop();
      observer.stale();
    } else if (!active) {
      void load();
    }
  }

  document.addEventListener('visibilitychange', syncVisibility);
  syncVisibility();
  return () => {
    stopped = true;
    document.removeEventListener('visibilitychange', syncVisibility);
    stop();
  };
}

/** The dialog is keyed by download id. Its local choices survive polling pauses. */
export function useTransferFiles(id: string, busy: boolean) {
  const [data, setData] = useState<TransferFiles | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [fresh, setFresh] = useState(false);
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => {
    setFresh(false);
    setRevision(value => value + 1);
  }, []);

  useLayoutEffect(() => {
    if (busy) return;
    return watchTransferFiles(id, {
      received: next => {
        // A transient metadata wait keeps the open editor and its unsaved selection mounted.
        setData(current => !next.ready && current?.ready ? current : next);
        setError(null);
        setFresh(next.ready);
      },
      failed: cause => {
        setFresh(false);
        setError(errorMessage(cause, 'The file list could not be refreshed.'));
        if (cause instanceof ApiError && [401, 403, 404].includes(cause.status)) setData(null);
      },
      stale: () => setFresh(false),
    });
  }, [id, busy, revision]);
  return {data, error, fresh, refresh, setData};
}
