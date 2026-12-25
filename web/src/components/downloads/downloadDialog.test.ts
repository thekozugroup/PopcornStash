import {afterEach, expect, it, vi} from 'vitest';
import {dismissDownloadDialog, restoreDownloadFocus} from './downloadDialog';

afterEach(() => vi.unstubAllGlobals());

it('Back requests cancellation of only the innermost prompt without forcing a busy dialog closed', () => {
  const prompt = new EventTarget();
  const parent = Object.assign(new EventTarget(), {querySelector: vi.fn().mockReturnValueOnce(prompt)});
  const cancel = vi.fn((event: Event) => event.preventDefault());
  const close = vi.fn();
  prompt.addEventListener('cancel', cancel);
  parent.addEventListener('cancel', close);
  dismissDownloadDialog(parent as unknown as HTMLDialogElement);
  expect(cancel).toHaveBeenCalledOnce();
  expect(cancel.mock.calls[0]![0].defaultPrevented).toBe(true);
  expect(close).not.toHaveBeenCalled();
  dismissDownloadDialog(parent as unknown as HTMLDialogElement);
  expect(close).toHaveBeenCalledOnce();
});

it('focuses the opener or a stable fallback if it disappeared, became disabled or cannot receive focus', () => {
  const page = {activeElement: null as HTMLElement | null};
  vi.stubGlobal('document', page);
  const fallback = {focus: vi.fn()} as unknown as HTMLElement;
  const trigger = {isConnected: true, matches: () => false, focus: () => { page.activeElement = trigger; }} as unknown as HTMLElement;
  restoreDownloadFocus(trigger, fallback);
  expect(page.activeElement).toBe(trigger);
  expect(fallback.focus).not.toHaveBeenCalled();
  for (const change of [{isConnected: false}, {matches: () => true}, {focus: () => {}}]) {
    page.activeElement = null;
    restoreDownloadFocus({...trigger, ...change} as HTMLElement, fallback);
  }
  expect(fallback.focus).toHaveBeenCalledTimes(3);
});
