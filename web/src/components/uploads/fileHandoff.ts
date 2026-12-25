import {createContext, use} from 'react';
import type {DownloadSession} from '../../api/client';

type SessionReader = () => DownloadSession | null;
type Receive = (files: File[], session: DownloadSession, libraryId?: string) => void;

export function sameSession(start: DownloadSession, current: DownloadSession | null): boolean {
  return !start.signal.aborted && current?.signal === start.signal && current.userId === start.userId;
}

// One pending navigation per signed-in shell. History can clone the token, but must
// never see the files (sharedFiles tracks the original objects in a WeakMap).
export function createFileHandoff() {
  let pending: {token: string; session: DownloadSession; files: File[]; libraryId?: string; clear: () => void} | null = null;
  let receiver = 0;

  function discardUnless(state?: unknown) {
    if (pending && pending.token !== state) pending.clear();
  }

  async function send(
    session: DownloadSession,
    files: File[],
    navigate: (token: string) => void | Promise<void>,
    libraryId?: string,
  ) {
    if (session.signal.aborted || !files.length) return;
    discardUnless();
    const token = crypto.randomUUID();
    const clear = () => {
      if (pending?.token !== token) return;
      pending = null;
      clearTimeout(timer);
      session.signal.removeEventListener('abort', clear);
    };
    // Navigation can resolve before React commits, or be blocked without rejecting.
    const timer = setTimeout(clear, 30_000);
    pending = {token, session, files, libraryId, clear};
    session.signal.addEventListener('abort', clear);
    try {
      await navigate(token);
    } catch {
      clear();
    }
  }

  function receive(state: unknown, current: SessionReader, accept: Receive) {
    if (!pending || pending.token !== state) return;
    if (!sameSession(pending.session, current())) {
      pending.clear();
      return;
    }
    // StrictMode may tear down the first effect and immediately mount a second one.
    const attempt = ++receiver;
    let active = true;
    queueMicrotask(() => {
      if (attempt !== receiver || !pending || pending.token !== state) return;
      const {session, files, libraryId, clear} = pending;
      clear();
      if (active && sameSession(session, current())) accept(files, session, libraryId);
    });
    return () => { active = false; };
  }

  return {send, receive, discardUnless};
}

export const FileHandoffContext = createContext<ReturnType<typeof createFileHandoff> | null>(null);

export function useFileHandoff() {
  const handoff = use(FileHandoffContext);
  if (!handoff) throw new Error('File handoffs require the signed-in app shell.');
  return handoff;
}
