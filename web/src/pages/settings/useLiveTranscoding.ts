import {useCallback, useEffect, useRef, useState} from 'react';
import {ApiError, libraries} from '../../api/client';
import {useStashEvents} from '../../api/events';
import type {ConversionPolicy, ConversionSavings, ConversionView} from '../../api/types';
import {formatBytes} from '../../lib/format';

export function samePolicy(a: ConversionPolicy, b: ConversionPolicy) {
  return a.enabled === b.enabled && a.codec === b.codec && a.quality === b.quality && a.compute === b.compute;
}

export function canRetry(policy: ConversionPolicy, draft: ConversionPolicy, stale: boolean) {
  return !stale && policy.enabled && samePolicy(policy, draft);
}

export function isActive(job: {state: string}) {
  return ['encoding', 'verifying', 'publishing'].includes(job.state);
}

export function canClear(jobs: {state: string}[], stale: boolean) {
  return !stale && jobs.some(job => ['complete', 'skipped', 'failed', 'cancelled'].includes(job.state));
}

export function percent(value: number) {
  const display = (n: number) => n.toLocaleString(undefined, {maximumFractionDigits: 1}) + '%';
  if (value > 0 && value < 0.1) return '<' + display(0.1);
  if (value > 99.9 && value < 100) return '>' + display(99.9);
  return display(value);
}

export function storageSummary({original_bytes, current_bytes, saved_bytes}: ConversionSavings) {
  const current = original_bytes > 0 ? current_bytes * 100 / original_bytes : 0;
  const saved = percent(original_bytes > 0 ? saved_bytes * 100 / original_bytes : 0);
  const usage = `Using ${formatBytes(current_bytes)} of ${formatBytes(original_bytes)}`;
  const savings = `${formatBytes(saved_bytes)} saved (${saved})`;
  return {current, usage, savings};
}

export function confirmation(name: string, policy: ConversionPolicy) {
  const codec = policy.codec === 'av1' ? 'AV1' : 'H.265';
  return {
    title: policy.enabled ? 'Permanently replace originals?' : 'Turn off conversion?',
    description: policy.enabled
      ? `You cannot undo replacements in “${name}”. Existing videos and new imports will be checked for ${codec} conversion. Only smaller, verified MKV files replace originals.`
      : `Stop active conversions in “${name}”. New imports will not be converted. Completed replacements will remain.`,
    actionLabel: policy.enabled ? 'Allow' : 'Turn off',
    actionVariant: 'primary' as const,
  };
}

export type ConversionScope = {id: string; name: string; policy: ConversionPolicy; policy_token?: string};

export function sameScope(a: ConversionScope, b: ConversionScope) {
  return a.id === b.id && a.name === b.name && a.policy_token === b.policy_token && samePolicy(a.policy, b.policy);
}

// A success belongs to one snapshot. Forget it permanently on a change, even
// if a later refresh restores the previous values on a server without tokens.
export function useConversionResult<T>(scopes: ConversionScope[], stale: boolean) {
  const [result, setResult] = useState<T & {message: string; saved?: ConversionScope}>();
  const saved = result?.saved;
  if (saved && (stale || !scopes.some(scope => sameScope(scope, saved)))) setResult(undefined);
  return [result, setResult] as const;
}

async function identifyLibrary(id: string, view: ConversionView, signal: AbortSignal) {
  if (('library_id' in view && view.library_id !== id) || ('id' in view && view.id !== id)) {
    throw new Error('Unexpected conversion library');
  }
  // Older conversion responses omit the name. Never borrow it from the
  // pre-write snapshot, since the library may have been renamed in between.
  if (view.library_name != null) return {...view, name: view.library_name};
  const library = await libraries.get(id, signal);
  if (library.id !== id) throw new Error('Unexpected library');
  return {...view, name: library.name};
}

async function readLibrary(id: string, signal: AbortSignal) {
  return identifyLibrary(id, await libraries.conversion(id, signal), signal);
}

// The save endpoint replaces the whole policy. Never apply a confirmation to
// a renamed library or silently undo changes from another settings session.
export async function checkLibrary(id: string, expected: Omit<ConversionScope, 'id'> & {id?: string}) {
  if (expected.id !== undefined && expected.id !== id) return false;
  const current = await readLibrary(id, AbortSignal.timeout(10000));
  return sameScope({id, ...current}, {...expected, id});
}

// A successful HTTP response can describe a different policy by the time the
// server reads it back. A save can advance the revision, but a retry cannot.
export async function writeConversion(scope: ConversionScope, change: ConversionPolicy | 'retry') {
  const {id, policy_token} = scope;
  const response = change === 'retry' ? await libraries.retryConversion(id, policy_token)
    : await libraries.saveConversion(id, change, policy_token);
  const next = await identifyLibrary(id, response, AbortSignal.timeout(10000));
  const expected = change === 'retry' ? scope.policy : change;
  if (next.name !== scope.name || !samePolicy(next.policy, expected) ||
      (policy_token !== undefined && !next.policy_token) ||
      (change === 'retry' && next.policy_token !== policy_token)) {
    throw new Error('Conversion settings changed');
  }
  return next;
}

export function useLiveConversion(id: string) {
  return useLiveSnapshot(useCallback((signal: AbortSignal) => readLibrary(id, signal), [id]));
}

export function useLiveTranscoding() {
  return useLiveSnapshot(libraries.transcoding);
}

export function isFresh(updated: number, now: number) {
  return updated > 0 && now - updated <= 10000;
}

export function accessLost(cause: unknown) {
  return cause instanceof ApiError && [401, 403, 404].includes(cause.status);
}

/** Serialize polling and owner actions. An open confirmation can outlive its snapshot. */
function useLiveSnapshot<T extends object>(read: (signal: AbortSignal) => Promise<T>) {
  const [data, setData] = useState<T>();
  const [error, setError] = useState(false);
  const [updated, setUpdated] = useState(0);
  const [now, setNow] = useState(0);
  const [busy, setBusy] = useState(false);
  const lastGood = useRef(0);
  const writing = useRef(false);
  const request = useRef<AbortController | null>(null);
  const refresh = useRef(() => {});
  useStashEvents({
    job: event => { if (event.kind === 'library_conversion') refresh.current(); },
    libraries: () => refresh.current(),
    library: () => refresh.current(),
  });
  const accept = useCallback((next: T) => {
    lastGood.current = Date.now();
    setData(next);
    setUpdated(lastGood.current);
    setError(false);
  }, []);
  function failed(cause: unknown) {
    lastGood.current = 0;
    setError(true);
    if (accessLost(cause)) {
      setData(undefined);
      setUpdated(0);
    }
  }
  useEffect(() => {
    let closed = false;
    let queued = false;
    const load = async () => {
      if (closed || writing.current) return;
      if (request.current) { queued = true; return; }
      const controller = new AbortController();
      request.current = controller;
      try {
        const next = await read(AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]));
        if (!controller.signal.aborted) accept(next);
      } catch (cause) {
        if (!controller.signal.aborted) failed(cause);
      } finally {
        if (request.current === controller) request.current = null;
        if (queued && !closed) { queued = false; void load(); }
      }
    };
    const reload = () => { setNow(Date.now()); void load(); };
    refresh.current = reload;
    const visible = () => { if (document.visibilityState === 'visible') reload(); };
    const timer = setInterval(visible, 2000);
    window.addEventListener('focus', reload);
    document.addEventListener('visibilitychange', visible);
    void load();
    return () => {
      closed = true;
      lastGood.current = 0;
      request.current?.abort();
      request.current = null;
      clearInterval(timer);
      window.removeEventListener('focus', reload);
      document.removeEventListener('visibilitychange', visible);
      refresh.current = () => {};
    };
  }, [accept, read]);

  async function mutate(write: () => Promise<T | ((current: T) => T)>, check?: () => Promise<boolean>) {
    const fresh = () => isFresh(lastGood.current, Date.now());
    if (writing.current || !fresh()) { refresh.current(); return false; }
    writing.current = true;
    request.current?.abort();
    setBusy(true);
    try {
      if (check && (!await check() || !fresh())) {
        failed(null);
        return false;
      }
      const next = await write();
      // A switch response covers just one library. Patch the newest overview
      // without treating the other libraries or jobs as newly refreshed.
      if (typeof next === 'function') {
        setData(current => current && next(current));
      } else if (lastGood.current) accept(next);
      return true;
    } catch (cause) {
      failed(cause);
      return false;
    } finally {
      writing.current = false;
      setBusy(false);
      refresh.current();
    }
  }
  return {data, updated, error, busy, mutate, stale: error || !isFresh(updated, now), reload: () => refresh.current()};
}
