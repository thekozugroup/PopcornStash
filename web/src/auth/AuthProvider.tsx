/**
 * Session state for the whole app, from `GET /api/auth/state`.
 *
 * The provider loads the state once, re-checks it whenever any API call
 * answers 401 (registered with the client), and exposes `refresh` for the
 * sign-in, setup and sign-out flows. It also hands the upload queue to the
 * person signed in, and signing out clears what they left on the device.
 */
import {createContext, use, useCallback, useEffect, useEffectEvent, useMemo, useRef, useState, type ReactNode} from 'react';
import {LayerProvider} from '@astryxdesign/core/Layer';
import {ApiError, auth, setUnauthorizedHandler, type DownloadSession} from '../api/client';
import type {AuthState, User} from '../api/types';
import {clearUploadsForSignOut, setUploadUser} from '../components/uploads/uploadQueue';
import {BrowserIdle, IDLE_WARNING_MS, type IdleDeadline} from './browserIdle';
import {IdleUploadNotice} from './IdleUploadNotice';

/** Signing out waits this long at most for the device's uploads to be cleaned up. */
const SIGN_OUT_CLEANUP_MS = 3000;

export type AuthStatus = 'loading' | 'ready' | 'error';

export interface AuthContextValue {
  status: AuthStatus;
  /** Last state from the server; null until the first answer. */
  state: AuthState | null;
  /** Set when the server could not be reached on the first load. */
  error: ApiError | null;
  user: User | null;
  isOwner: boolean;
  idleExpired: boolean;
  idleFilesCleared: boolean;
  downloadSession: () => DownloadSession | null;
  refresh: (afterPasskey?: boolean) => Promise<AuthState | null>;
  signOut: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function deadlineOf(state: AuthState | null): IdleDeadline | undefined {
  if (state?.idle_expires_at == null || state.server_time == null) return undefined;
  return {idle_expires_at: state.idle_expires_at, server_time: state.server_time};
}

export function AuthProvider({children}: {children: ReactNode}) {
  const [status, setStatus] = useState<AuthStatus>('loading');
  const [state, setState] = useState<AuthState | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [idleLock, setIdleLock] = useState<'idle' | 'files' | null>(null);
  const [warningUser, setWarningUser] = useState<string | null>(null);
  const filesAtRisk = useRef<(() => boolean) | null>(null);
  const checkRefresh = useRef<((next: AuthState) => void) | null>(null);
  const generation = useRef(0);
  const inflight = useRef<Promise<AuthState | null> | null>(null);
  const idleLocked = useRef(false);
  const browserChannel = useRef<BroadcastChannel | null>(null);
  const downloads = useRef<{userId: string; controller: AbortController} | null>(null);

  // Reject late state responses and focus refreshes until a fresh passkey succeeds.
  const invalidate = useCallback(() => {
    idleLocked.current = true;
    generation.current += 1;
    inflight.current = null;
    setWarningUser(null);
    downloads.current?.controller.abort();
    downloads.current = null;
    setUploadUser(null);
    setState(current => current ? {...current, authenticated: false, user: null} : current);
  }, []);

  const refresh = useCallback((afterPasskey = false): Promise<AuthState | null> => {
    if (afterPasskey) { idleLocked.current = false; generation.current += 1; inflight.current = null; }
    if (inflight.current) return inflight.current;
    const epoch = generation.current;
    const pending = auth
      .state()
      .then(next => {
        if (idleLocked.current || epoch !== generation.current) return null;
        if (afterPasskey) setIdleLock(null);
        else checkRefresh.current?.(next);
        if (idleLocked.current || epoch !== generation.current) return null;
        // Only a current auth response can hand the queue to a new owner.
        const id = next.authenticated ? (next.user?.id ?? null) : null;
        if (afterPasskey || downloads.current?.userId !== id) {
          downloads.current?.controller.abort();
          downloads.current = id ? {userId: id, controller: new AbortController()} : null;
        }
        setUploadUser(id);
        setState(next);
        setError(null);
        setStatus('ready');
        return next;
      })
      .catch((cause: unknown) => {
        if (idleLocked.current || epoch !== generation.current) return null;
        const apiError =
          cause instanceof ApiError ? cause : new ApiError('unknown', 'Something went wrong.', 0);
        setError(apiError);
        setStatus(current => (current === 'ready' ? 'ready' : 'error'));
        return null;
      })
      .finally(() => {
        if (inflight.current === pending) inflight.current = null;
      });
    inflight.current = pending;
    return pending;
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  // Any 401 from an authenticated call means the session ended: re-check.
  useEffect(() => setUnauthorizedHandler(() => void refresh()), [refresh]);

  const userId = state?.authenticated ? (state.user?.id ?? null) : null;
  const initialState = useEffectEvent(() => state);
  useEffect(() => {
    if (!userId) return;
    const initial = initialState();
    const idle = new BrowserIdle(Date.now(), deadlineOf(initial));
    const channel = typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel('popcornstash-browser-activity');
    browserChannel.current = channel;
    let disposed = false;
    let pending = false;
    let timer: ReturnType<typeof setTimeout>;
    const lock = () => {
      if (disposed || idleLocked.current) return;
      setIdleLock(filesAtRisk.current?.() ? 'files' : 'idle');
      void clearUploadsForSignOut().catch(() => undefined);
      invalidate();
      // Older servers have no idle enforcement. Keep the local gate closed even
      // when this best-effort revocation cannot reach one.
      if (initial?.idle_expires_at == null) {
        channel?.postMessage('sign-out');
        void auth.logout().catch(() => undefined);
      }
    };
    const check = () => {
      clearTimeout(timer);
      if (disposed || idleLocked.current) return;
      const now = Date.now();
      if (idle.check(now)) { lock(); return; }
      setWarningUser(idle.remaining(now) <= IDLE_WARNING_MS ? userId : null);
      timer = setTimeout(check, idle.nextCheck(now));
    };
    const acknowledge = (next: IdleDeadline) => {
      if (disposed) return;
      idle.acknowledge(Date.now(), next);
      check();
    };
    // A focus/401 refresh must not recreate the clock, reset input throttling
    // or replace a newer acknowledgement with an older response.
    const onRefresh = (next: AuthState) => {
      const deadline = deadlineOf(next);
      if (next.authenticated && next.user?.id === userId && deadline) acknowledge(deadline);
      // A background 401 can beat the deadline timer by the network delay.
      else if (!next.authenticated && idle.check(Date.now(), next.server_time)) lock();
    };
    checkRefresh.current = onRefresh;
    if (channel) channel.onmessage = (event: MessageEvent<unknown>) => {
      if (disposed || idleLocked.current) return;
      // Only the initiating tab cleans up partials, while it still owns the cookie.
      if (event.data === 'sign-out') {
        invalidate();
        return;
      }
      if (event.data !== 'activity') return;
      // Keep identity and session data out of broadcasts. Reading state does not extend the lease.
      void auth.state().then(next => {
        if (disposed || idleLocked.current) return;
        onRefresh(next);
        if (!idleLocked.current && (!next.authenticated || next.user?.id !== userId)) invalidate();
      }).catch(() => undefined);
    };
    const input = (event: Event) => {
      check();
      if (idleLocked.current || !event.isTrusted || pending || !idle.input(Date.now())) return;
      pending = true;
      void auth.activity().then(next => {
        if (disposed || idleLocked.current) return;
        acknowledge(next);
        channel?.postMessage('activity');
      }).catch(cause => {
        if (cause instanceof ApiError && cause.status === 401) lock();
      }).finally(() => { pending = false; });
    };
    const wake = () => { check(); if (!idleLocked.current) void refresh(); };
    const events = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart'] as const;
    events.forEach(name => window.addEventListener(name, input, {capture: true, passive: true}));
    window.addEventListener('focus', wake);
    document.addEventListener('visibilitychange', check);
    check();
    return () => {
      disposed = true;
      clearTimeout(timer);
      checkRefresh.current = null;
      browserChannel.current = null;
      channel?.close();
      events.forEach(name => window.removeEventListener(name, input, true));
      window.removeEventListener('focus', wake);
      document.removeEventListener('visibilitychange', check);
    };
  }, [userId, refresh, invalidate]);

  const signOut = useCallback(async () => {
    browserChannel.current?.postMessage('sign-out');
    downloads.current?.controller.abort();
    idleLocked.current = true;
    try {
      // Nothing this person uploads or shares on the device is left for the next one.
      await Promise.race([
        clearUploadsForSignOut(),
        new Promise(resolve => setTimeout(resolve, SIGN_OUT_CLEANUP_MS)),
      ]).catch(() => undefined);
      await auth.logout();
    } finally {
      invalidate();
    }
  }, [invalidate]);

  const downloadSession = useCallback(() => {
    const active = downloads.current;
    if (!active || active.userId !== userId || active.controller.signal.aborted) return null;
    return {userId: active.userId, signal: active.controller.signal};
  }, [userId]);

  const value = useMemo<AuthContextValue>(() => {
    const user = state?.authenticated ? state.user : null;
    return {
      status,
      state,
      error,
      user,
      isOwner: user?.role === 'owner',
      idleExpired: idleLock !== null,
      idleFilesCleared: idleLock === 'files',
      downloadSession,
      refresh,
      signOut,
    };
  }, [status, state, error, refresh, signOut, idleLock, downloadSession]);

  return (
    <AuthContext value={value}>
      {/* Clear the entire private surface on lock, including persistent toasts and live regions. */}
      <LayerProvider key={userId}>
        {children}
        {userId && <IdleUploadNotice ref={filesAtRisk} userId={userId} warning={warningUser === userId} />}
      </LayerProvider>
    </AuthContext>
  );
}

export function useAuth(): AuthContextValue {
  const value = use(AuthContext);
  if (!value) throw new Error('useAuth must be used inside <AuthProvider>.');
  return value;
}
