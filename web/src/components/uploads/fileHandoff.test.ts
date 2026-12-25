import {afterEach, expect, it, vi} from 'vitest';
import {createFileHandoff} from './fileHandoff';

afterEach(() => {
  vi.useRealTimers();
});

function fixture() {
  const controller = new AbortController();
  const session = {userId: 'first', signal: controller.signal};
  const files = [new File(['a'], 'fixture.bin'), new File(['b'], 'fixture.torrent')];
  const handoff = createFileHandoff();
  const accept = vi.fn();
  const navigate = vi.fn<(token: string) => void>();
  return {handoff, controller, session, files, navigate, accept};
}

it('passes only a token through history and delivers the original files once across effect replay', async () => {
  const {handoff, session, files, navigate, accept} = fixture();
  await handoff.send(session, files, navigate, 'destination');
  expect(navigate).toHaveBeenCalledWith(expect.any(String));
  const state = structuredClone(navigate.mock.calls[0]![0]);
  expect(state).toMatch(/^[a-f0-9-]{36}$/);
  handoff.discardUnless(state);
  const current = () => ({...session});
  handoff.receive(state, current, accept)?.();
  handoff.receive(state, current, accept);
  await Promise.resolve();
  handoff.receive(state, current, accept);
  await Promise.resolve();
  expect(accept).toHaveBeenCalledTimes(1);
  expect(accept).toHaveBeenCalledWith(files, session, 'destination');
  files.forEach((file, index) => expect(accept.mock.calls[0]![0][index]).toBe(file));
});

it.each(['account', 'new sign-in', 'sign-out'])('rejects a session change before the upload microtask: %s', async change => {
  const {handoff, controller, session, files, navigate, accept} = fixture();
  await handoff.send(session, files, navigate);
  const token = navigate.mock.calls[0]![0];
  let current = session;
  handoff.receive(token, () => current, accept);
  if (change === 'account') current = {...session, userId: 'second'};
  if (change === 'new sign-in') current = {...session, signal: new AbortController().signal};
  if (change === 'sign-out') controller.abort();
  await Promise.resolve();
  handoff.receive(token, () => session, accept);
  await Promise.resolve();
  expect(accept).not.toHaveBeenCalled();
});

it('a receiver that unmounts before delivery leaves nothing for a later visit', async () => {
  const {handoff, session, files, navigate, accept} = fixture();
  await handoff.send(session, files, navigate);
  const token = navigate.mock.calls[0]![0];
  handoff.receive(token, () => session, accept)?.();
  await Promise.resolve();
  handoff.receive(token, () => session, accept);
  await Promise.resolve();
  expect(accept).not.toHaveBeenCalled();
});

it('discards unclaimed files on abort, shell unmount, failed navigation or timeout', async () => {
  vi.useFakeTimers();
  const {handoff, controller, session, files, navigate, accept} = fixture();
  await handoff.send(session, files, navigate);
  expect(vi.getTimerCount()).toBe(1);
  handoff.discardUnless();
  expect(vi.getTimerCount()).toBe(0);
  await handoff.send(session, files, () => Promise.reject(new Error('navigation failed')));
  expect(vi.getTimerCount()).toBe(0);
  await handoff.send(session, files, navigate);
  vi.advanceTimersByTime(30_000);
  expect(vi.getTimerCount()).toBe(0);
  handoff.receive(navigate.mock.calls[1]![0], () => session, accept);
  await Promise.resolve();
  expect(accept).not.toHaveBeenCalled();
  await handoff.send(session, files, navigate);
  controller.abort();
  expect(vi.getTimerCount()).toBe(0);
  await handoff.send(session, files, navigate);
  expect(navigate).toHaveBeenCalledTimes(3);
  for (const [token] of navigate.mock.calls) handoff.receive(token, () => session, accept);
  await Promise.resolve();
  expect(accept).not.toHaveBeenCalled();
});

it('a superseded navigation cannot consume or clear a newer drop', async () => {
  const {handoff, session, files, navigate, accept} = fixture();
  await handoff.send(session, files, navigate);
  await handoff.send(session, files.slice(1), navigate);
  handoff.receive(navigate.mock.calls[0]![0], () => session, accept);
  handoff.receive(navigate.mock.calls[1]![0], () => session, accept);
  await Promise.resolve();
  expect(accept).toHaveBeenCalledTimes(1);
  expect(accept.mock.calls[0]![0]).toEqual(files.slice(1));
});
