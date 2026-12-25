/** Use the same guarded dismissal as Escape, including the nested Finish prompt.
 * React Router owns the history entry. Never push a duplicate or replay a drop. */
export function dismissDownloadDialog(dialog: HTMLDialogElement) {
  const top = dialog.querySelector<HTMLDialogElement>('dialog[open]') ?? dialog;
  top.dispatchEvent(new Event('cancel', {cancelable: true}));
}

export function restoreDownloadFocus(trigger: HTMLElement | null, fallback: HTMLElement | null) {
  if (trigger?.isConnected && !trigger.matches(':disabled, [aria-disabled="true"]')) {
    trigger.focus();
    if (document.activeElement === trigger) return;
  }
  fallback?.focus();
}
