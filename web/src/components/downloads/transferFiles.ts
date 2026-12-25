import type {TransferFile, TransferFiles} from '../../api/downloadFiles';
import {formatBytes, formatCount} from '../../lib/format';

/** Progress and row order can change without changing what the user reviewed. */
export function sameReview(reviewed: TransferFiles, latest: TransferFiles) {
  if (!latest.ready || reviewed.review_required !== latest.review_required ||
      reviewed.files.length !== latest.files.length) return false;
  const rows = new Map(latest.files.map(file => [file.index, file]));
  return rows.size === latest.files.length && reviewed.files.every(file => {
    const row = rows.get(file.index);
    return row && row.path === file.path && row.size === file.size && row.selected === file.selected;
  });
}

/** Apply local choices to the reviewed selection. */
export function selectedFiles(files: TransferFile[], edits?: ReadonlyMap<number, boolean>) {
  return new Set(files.filter(file => edits?.get(file.index) ?? file.selected).map(file => file.index));
}

/** Only change the rows acted on. A poll may temporarily agree with a previous edit. */
export function chooseFiles(edits: ReadonlyMap<number, boolean>, rows: TransferFile[], checked: boolean) {
  const next = new Map(edits);
  for (const file of rows) next.set(file.index, checked);
  return next;
}

/** Filter replaces the entire selection, including files outside the search results. */
export function selectionEdits(files: TransferFile[], selection: ReadonlySet<number>) {
  return new Map(files.map(file => [file.index, selection.has(file.index)] as const));
}

export function fileWindow(files: TransferFile[], search: string, limit: number) {
  const needle = search.trim().toLocaleLowerCase();
  const matches = needle ? files.filter(file => file.path.toLocaleLowerCase().includes(needle)) : files;
  return {visible: matches.slice(0, limit), count: matches.length};
}

function verifiedBytes(file: TransferFile) {
  const done = file.verified_bytes;
  if (!Number.isSafeInteger(file.size) || done == null || !Number.isSafeInteger(done) || done < 0 || done > file.size) return null;
  return done;
}

export function isVerified(file: TransferFile) {
  return file.complete === true && verifiedBytes(file) === file.size;
}

export function canSkipFile(file: TransferFile) {
  const bytes = verifiedBytes(file);
  return file.selected && file.complete === false && bytes !== null && bytes < file.size;
}

function fileSize(bytes: number) {
  return formatBytes(bytes).replaceAll(' ', '\u00a0');
}

export function fileProgressText(file: TransferFile, review: boolean, checked: boolean) {
  const done = verifiedBytes(file);
  let state: string;
  if (!checked) state = review || !file.selected ? 'Skipped' : 'Will skip';
  else if (!file.selected) state = review ? 'Selected' : 'Will download';
  else if (isVerified(file)) state = 'Complete';
  else if (review && (done === null || done === 0)) state = 'Selected';
  else if (done === null) state = 'Progress unavailable';
  else if (file.size === 0 || done === file.size) state = 'Verifying';
  else state = `${Math.floor(done / file.size * 100)}%`;
  const bytes = done === null || isVerified(file) || (review && done === 0) || file.size === 0
    ? fileSize(file.size) : `${fileSize(done)} of ${fileSize(file.size)}`;
  // An en space separates the two readings on wide rows and doubles as
  // the wrap opportunity on small screens, with no stranded punctuation.
  return `${state}\u2002${bytes}`;
}

export function finishPlan(files: TransferFile[]) {
  const selected = files.filter(file => file.selected);
  for (const file of selected) {
    const bytes = verifiedBytes(file);
    if (bytes === null || typeof file.complete !== 'boolean' || file.complete !== (bytes === file.size)) return null;
  }
  const expectedComplete = new Set(selected.filter(isVerified).map(file => file.index));
  const completed = expectedComplete.size;
  if (!completed) return null;
  return {
    expectedSelected: selected.map(file => file.index).sort((a, b) => a - b),
    expectedComplete,
    completed,
    selected: selected.length,
    description: `${completed} of ${formatCount(selected.length, 'selected file')} ${selected.length === 1 ? 'is' : 'are'} complete. Finishing stops downloading and sharing. The server will send fully downloaded, verified selections for sorting and discard unfinished and skipped files.`,
  };
}

export type FinishPlan = NonNullable<ReturnType<typeof finishPlan>>;

/** More reviewed files may finish. Changing membership or losing verified data needs a new confirmation. */
export function stillMatchesConfirmation(reviewed: FinishPlan, current: FinishPlan | null) {
  return current !== null
    && reviewed.expectedSelected.length === current.expectedSelected.length
    && reviewed.expectedSelected.every((index, position) => index === current.expectedSelected[position])
    && [...reviewed.expectedComplete].every(index => current.expectedComplete.has(index));
}
