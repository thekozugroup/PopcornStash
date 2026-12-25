import * as stylex from '@stylexjs/stylex';
import {AlertDialog} from '@astryxdesign/core/AlertDialog';
import {Banner} from '@astryxdesign/core/Banner';
import {Button} from '@astryxdesign/core/Button';
import {CheckboxInput} from '@astryxdesign/core/CheckboxInput';
import {Dialog, DialogHeader} from '@astryxdesign/core/Dialog';
import {HStack, Layout, LayoutContent, LayoutFooter, VStack} from '@astryxdesign/core/Layout';
import {Divider} from '@astryxdesign/core/Divider';
import {MoreMenu} from '@astryxdesign/core/MoreMenu';
import {Text} from '@astryxdesign/core/Text';
import {TextInput} from '@astryxdesign/core/TextInput';
import {Check, SlidersHorizontal} from 'lucide-react';
import {useEffect, useId, useMemo, useRef, useState, type KeyboardEvent, type ReactNode} from 'react';
import {ApiError, downloads as api} from '../../api/client';
import {finishCompletedFiles, type TransferFile, type TransferFiles} from '../../api/downloadFiles';
import type {Download, TorrentFileKind} from '../../api/types';
import {errorMessage} from '../../lib/errors';
import {formatBytes, formatCount} from '../../lib/format';
import {BreakableAddress} from '../BreakableName';
import {FileRulesEditor} from './FileRulesEditor';
import {restoreDownloadFocus} from './downloadDialog';
import {TorrentTypeChoices} from './TorrentTypeChoices';
import {draftFromRules, filterKey, selectionFromFilters, type FileRuleDraft, type FileRuleError} from './fileRules';
import {defaultFileKinds} from './fileSelection';
import {canSkipFile, chooseFiles, fileProgressText, fileWindow, finishPlan, sameReview, selectedFiles, selectionEdits, stillMatchesConfirmation, type FinishPlan} from './transferFiles';
import {checkTransferFiles, skipReviewedFile, useTransferFiles} from './useTransferFiles';
import './TorrentFilesDialog.css';

const PAGE_SIZE = 100;
function changedReview(review: boolean) {
  const recovery = review ? 'Close and reopen Files to review the latest selection.'
    : 'Choose Cancel edits to discard your draft and see the latest selection.';
  return `The selection or download status changed. Your choices are still shown. ${recovery}`;
}

// Keep the page and footer still. Focus gives keyboard users a starting point for Tab.
function focusInPicker(body: HTMLElement | null, target: HTMLElement | null, context?: HTMLElement | null) {
  if (!target || !body) return;
  target.focus({preventScroll: true});
  const region = body.getBoundingClientRect();
  const offset = (context ?? target).getBoundingClientRect().top - region.top - 6;
  // Include the label or preceding settings when they fit above the control.
  const box = target.getBoundingClientRect();
  body.scrollTop += context && box.height <= region.height ? Math.max(offset, box.bottom - region.bottom + 6) : offset;
}

function revealInPicker(body: HTMLElement, target: HTMLElement) {
  const region = body.getBoundingClientRect();
  const box = target.getBoundingClientRect();
  // For a filename taller than the viewport, leave the browser on the checkbox.
  if (box.height > region.height || region.height === 0) return;
  // Client rectangles scale during entry, scroll offsets are in layout pixels.
  const scale = body.offsetHeight / region.height;
  const gap = Math.min(4, (region.height - box.height) / 2);
  if (box.top < region.top + gap) body.scrollTop += (box.top - region.top - gap) * scale;
  else if (box.bottom > region.bottom - gap) body.scrollTop += (box.bottom - region.bottom + gap) * scale;
}

const styles = stylex.create({
  scroll: {overscrollBehaviorY: 'contain', touchAction: 'pan-y pinch-zoom', containerType: 'inline-size'},
  search: {display: 'grid', gridTemplateColumns: 'minmax(0, 1fr) auto', alignItems: 'center', gap: 8},
  fileRow: {display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8, paddingBlock: 8},
  fileInfo: {display: 'flex', flexDirection: 'column', flex: '1 1 10rem', gap: 4, minWidth: 0, overflowWrap: 'anywhere'},
  skip: {flexShrink: 0, marginInlineStart: 'auto'},
  file: {minWidth: 0, overflowWrap: 'anywhere', fontVariantNumeric: 'tabular-nums'},
  list: {listStyle: 'none', padding: 0, margin: 0},
});

interface DialogProps {
  download: Download;
  onClose: () => void;
  onSaved: (message: string, updated?: Download) => void;
}

export function TorrentFilesDialog({download, onSaved, onClose}: DialogProps) {
  const [busy, setBusy] = useState(false);
  const {data, error, fresh, refresh, setData} = useTransferFiles(download.id, busy);
  // Pin the whole review, including untouched rows, until an explicit cancel or successful Start.
  const [reviewed, setReviewed] = useState<TransferFiles | null>(null);
  if (!reviewed && data?.ready && data.review_required) setReviewed(data);
  if (reviewed && !data) setReviewed(null);
  const changed = useMemo(() => !!reviewed && !!data && !sameReview(reviewed, data), [reviewed, data]);
  const close = (open: boolean) => { if (!open && !busy) onClose(); };
  const review = (reviewed ?? data)?.review_required === true;
  const header = <DialogHeader title={review ? <>Review<span className="torrent-detail"> torrent</span></> :
    <><span className="torrent-detail">Torrent </span>files</>} onOpenChange={close} />;
  const source = <Text as="p" type="supporting" color="secondary"><BreakableAddress address={download.name} /></Text>;
  const loadError = error && <Banner status="error" title="Files could not be refreshed" description={error}
    collapsible={false} endContent={<Button label="Try again" variant="secondary" onClick={refresh} />} />;

  return <Dialog data-download-dialog className="torrent-review" isOpen onOpenChange={close} purpose="form" width={660} maxHeight="calc(100dvh - var(--spacing-6))" padding={3}>
    {data?.ready ? <FilePicker key={review ? 'review' : 'transfer'} data={changed && reviewed ? reviewed : data}
      reviewed={reviewed} changed={changed} onEdit={setReviewed} download={download} header={header} source={source}
      fresh={fresh} refresh={refresh} loadError={loadError} onSkip={index => setData(current => current && ({
        ...current, files: current.files.map(file => file.index === index ? {...file, selected: false} : file),
      }))} onStart={indices => {
        setReviewed(null);
        setData(current => current && ({
          ...current, review_required: false, files: current.files.map(file => ({...file, selected: indices.has(file.index)})),
        }));
      }} busy={busy} setBusy={setBusy} onSaved={onSaved} onClose={onClose} />
      : <Layout header={header} content={<LayoutContent><VStack gap={2}>
        {source}
        {loadError || <Text as="p" color="secondary" role="status">Fetching the file list. Waiting for a peer to share the torrent details.</Text>}
      </VStack></LayoutContent>} footer={<LayoutFooter><Button label="Close" variant="secondary" onClick={onClose} /></LayoutFooter>} />}
  </Dialog>;
}

interface PickerProps extends DialogProps {
  data: TransferFiles;
  reviewed: TransferFiles | null;
  changed: boolean;
  onEdit: (snapshot: TransferFiles | null) => void;
  fresh: boolean;
  refresh: () => void;
  header: ReactNode;
  source: ReactNode;
  loadError: ReactNode;
  onSkip: (index: number) => void;
  onStart: (indices: Set<number>) => void;
  busy: boolean;
  setBusy: (busy: boolean) => void;
}

function initialFilters(data: TransferFiles) {
  const draft = {...draftFromRules(data.rules), enabled: true};
  const types = data.rules?.file_types ?? defaultFileKinds;
  return {draft, types, edits: new Map<number, boolean>()};
}

function FilePicker({data, reviewed, changed, onEdit, fresh, refresh, download, header, source, loadError, busy, setBusy, onSaved, onClose, onSkip, onStart}: PickerProps) {
  const review = data.review_required === true;
  const [applied, setApplied] = useState(() => initialFilters(data));
  const [draft, setDraft] = useState(applied.draft);
  const [types, setTypes] = useState(applied.types);
  const [edits, setEdits] = useState(applied.edits);
  const canEdit = download.state !== 'queued';
  const editing = !!reviewed;
  const [rejected, setRejected] = useState(false);
  const conflict = changed || rejected;
  const [replacement, setReplacement] = useState<Set<number> | null>(null);
  if (conflict && replacement) setReplacement(null);
  const pendingFilters = useMemo(() => {
    if (draft === applied.draft && types === applied.types) return false;
    const key = filterKey(draft, types);
    return key === null || key !== filterKey(applied.draft, applied.types);
  }, [draft, types, applied]);
  const [outcome, setOutcome] = useState<FileRuleError | {count: number}>();
  const filterError = outcome && 'field' in outcome ? outcome : undefined;
  const filterResult = useRef<HTMLDivElement>(null);
  const filterTarget = useRef<HTMLElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const primary = useRef<HTMLButtonElement>(null);
  const viewFiles = useRef<HTMLButtonElement>(null);
  const shortcutHint = useId();
  const hint = useRef<HTMLParagraphElement>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const scroll = useRef<HTMLDivElement>(null);
  const recovery = useRef<HTMLDivElement>(null);
  const recoveryId = useId();
  // Wait for Astryx to close any nested confirmation and restore its trigger first.
  useEffect(() => {
    if (!outcome) return;
    const body = scroll.current;
    if (!filterError) return focusInPicker(body, filterResult.current);
    const invalid = body?.querySelector<HTMLInputElement>('input[aria-invalid="true"]') ?? null;
    // Paired size fields use display: contents, so their wrappers have no box.
    focusInPicker(body, invalid, invalid?.labels?.[0]);
  }, [outcome, filterError]);
  const [search, setSearch] = useState('');
  const [shown, setShown] = useState(PAGE_SIZE);
  const rowId = useId();
  const actionCheck = useRef<AbortController | null>(null);
  useEffect(() => () => actionCheck.current?.abort(), []);
  const [confirmation, setConfirmation] = useState<FinishPlan | null>(null);
  const finishOrigin = useRef<HTMLButtonElement | null>(null);
  const searchInput = useRef<HTMLInputElement>(null);
  useEffect(() => {
    if (confirmation || !finishOrigin.current) return;
    if (!actionError) restoreDownloadFocus(finishOrigin.current, searchInput.current);
    finishOrigin.current = null;
  }, [confirmation, actionError]);
  useEffect(() => {
    if (actionError || conflict) focusInPicker(scroll.current, recovery.current);
  }, [actionError, conflict]);
  const [skipping, setSkipping] = useState<number | null>(null);
  const files = data.files;
  const selected = useMemo(() => selectedFiles(files, editing ? edits : undefined), [files, editing, edits]);
  const dirty = useMemo(() => files.some(file => selected.has(file.index) !== file.selected), [files, selected]);
  const {visible, count} = useMemo(() => fileWindow(files, search, shown), [files, search, shown]);
  const hiddenSelected = selected.size - visible.filter(file => selected.has(file.index)).length;
  const selectedBytes = useMemo(() => files.reduce((sum, file) => sum + (selected.has(file.index) ? file.size : 0), 0), [files, selected]);
  const plan = fresh && !loadError && data.review_required === false && !editing ? finishPlan(files) : null;
  if (confirmation && !stillMatchesConfirmation(confirmation, plan)) {
    setConfirmation(null);
    if (fresh) setActionError('The file list changed. Review the latest selection and progress before finishing.');
  } else if (confirmation && plan && plan.completed > confirmation.completed) {
    // Every completion shown in the open confirmation must still be verified at Finish.
    setConfirmation(plan);
  }
  const canSave = fresh && !busy && !loadError && !conflict && selected.size > 0 && !pendingFilters && !filterError && (review || (canEdit && dirty));
  const canFinish = !!plan && !busy && !loadError && !editing;
  const [overflowing, setOverflowing] = useState(false);
  useEffect(() => {
    const rows = list.current;
    const body = scroll.current;
    if (!editing || !rows || !body) return;
    // A partial page can still take many screens at large text sizes.
    const observer = new ResizeObserver(() => setOverflowing(rows.offsetHeight > body.clientHeight));
    observer.observe(rows);
    observer.observe(body);
    return () => observer.disconnect();
  }, [editing]);
  const shortcuts = editing && !busy && !conflict && overflowing;

  function changeFilters(next: FileRuleDraft, nextTypes: TorrentFileKind[]) {
    setDraft(next);
    setTypes(nextTypes);
    setOutcome(undefined);
  }
  function returnToFilters() {
    const fields = scroll.current?.querySelector<HTMLElement>('.torrent-size-fields');
    focusInPicker(scroll.current, filterTarget.current, fields);
  }
  function jumpFromFile(event: KeyboardEvent) {
    if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    if (event.key !== 'Home' && event.key !== 'End') return;
    event.preventDefault();
    if (event.key === 'Home') returnToFilters();
    else (canSave ? primary : viewFiles).current?.focus();
  }
  function replaceSelection(matches: Set<number>) {
    const next = selectionEdits(files, matches);
    setApplied({draft, types, edits: next});
    setEdits(next);
    setOutcome({count: matches.size});
    setReplacement(null);
  }
  function applyFilters() {
    const result = selectionFromFilters(files, draft, types);
    if (!result.selected) {
      setOutcome(result);
      return result.field;
    }
    // Protect manual checks and unchecks, including bulk changes hidden by search.
    const matches = result.selected;
    const overridesManual = files.some(({index, selected: original}) => {
      const checked = selected.has(index);
      return checked !== (applied.edits.get(index) ?? original) && checked !== matches.has(index);
    });
    if (overridesManual) setReplacement(matches);
    else replaceSelection(matches);
  }
  async function runAction(write: (signal: AbortSignal) => Promise<void>) {
    if (actionCheck.current || document.hidden) return;
    const controller = new AbortController();
    actionCheck.current = controller;
    setActionError(null);
    setBusy(true);
    try {
      await write(controller.signal);
    } catch (cause) {
      if (controller.signal.aborted) return;
      if (editing && cause instanceof ApiError && cause.status === 409) setRejected(true);
      else setActionError(errorMessage(cause, 'The file status could not be checked. Review the refreshed files before trying again.'));
    } finally {
      actionCheck.current = null;
      // Only a new GET, started after this attempt, may enable another write.
      refresh();
      setSkipping(null);
      setConfirmation(null);
      setBusy(false);
    }
  }

  function save() {
    if (!canSave || !reviewed) return;
    return runAction(async signal => {
      // Older servers may ignore expected_selected. Also check before sending to them.
      const latest = await checkTransferFiles(download.id, signal);
      if (signal.aborted || document.hidden) return;
      if (!sameReview(reviewed, latest)) {
        setRejected(true);
        return;
      }
      const expected = [...selectedFiles(reviewed.files)];
      if (review) {
        const updated = await api.startTorrent(download.id, [...selected], expected, signal);
        if (signal.aborted) return;
        onStart(selected);
        onSaved(updated.state === 'queued' ? 'Download queued.' : 'Download started.', updated);
      } else {
        await api.selectFiles(download.id, [...selected], expected, signal);
        if (signal.aborted) return;
        onSaved('File selection saved.');
        onClose();
      }
    });
  }
  function skip(file: TransferFile) {
    if (!fresh || busy || loadError || editing || selected.size <= 1 || data.review_required !== false) return;
    return runAction(async signal => {
      setSkipping(file.index);
      if (!await skipReviewedFile(download.id, file, signal)) {
        setActionError('The file list changed. Check the latest files before skipping.');
        return;
      }
      if (signal.aborted) return;
      onSkip(file.index);
      onSaved('File skipped.');
    });
  }

  function finish() {
    if (!confirmation || !stillMatchesConfirmation(confirmation, plan) || !canFinish) return;
    return runAction(async signal => {
      const latest = await checkTransferFiles(download.id, signal);
      if (signal.aborted || document.hidden) return;
      if (!latest.ready || latest.review_required !== false || !stillMatchesConfirmation(confirmation, finishPlan(latest.files))) {
        setActionError('The file status changed. Review the latest progress before finishing.');
        return;
      }
      const updated = await finishCompletedFiles(download.id, confirmation, signal);
      if (signal.aborted) return;
      onSaved('Completed files sent for sorting.', updated);
      onClose();
    });
  }

  return <>
    <Layout header={header} content={<LayoutContent ref={scroll} xstyle={styles.scroll} label="Torrent file review" role="region"
      onFocus={event => {
        if (!event.target.matches(':focus-visible')) return;
        const target = event.target.closest<HTMLElement>('li, .torrent-size-fields :is(.astryx-text-input, .astryx-selector)');
        if (target && event.currentTarget.contains(target)) revealInPicker(event.currentTarget, target);
      }}><VStack gap={2}>
      {loadError}
      {(conflict || actionError) && <Banner ref={recovery} tabIndex={-1} className="torrent-recovery" status="error"
        title="Check the torrent files" aria-describedby={recoveryId} collapsible={false}
        description={<span id={recoveryId}>{conflict ? changedReview(review) : actionError}</span>} />}
      {source}
      {!review && (canEdit || editing) && <HStack><Button label={editing ? 'Cancel edits' : 'Edit selection'} variant="secondary"
        isDisabled={busy} aria-expanded={editing} onClick={() => {
          setRejected(false);
          setActionError(null);
          const initial = initialFilters(data);
          setApplied(initial);
          setEdits(initial.edits);
          changeFilters(initial.draft, initial.types);
          onEdit(editing ? null : data);
        }} /></HStack>}
      {editing && <>
        <TorrentTypeChoices value={types} onChange={next => changeFilters(draft, next)} disabled={busy || conflict} />
        <FileRulesEditor filterTarget={element => { filterTarget.current = element; }}
          value={draft} onChange={next => changeFilters(next, types)} disabled={busy || conflict}
          onDiscard={() => changeFilters(applied.draft, applied.types)}
          onFilter={applyFilters} error={filterError} pending={pendingFilters} noTypes={types.length === 0} />
        {outcome && 'count' in outcome && <div ref={filterResult} tabIndex={-1} className="torrent-filter-result">
          <Text as="p" type="supporting" color="secondary" role="status">
            {outcome.count ? `Filter matched ${formatCount(outcome.count, 'file')} across this torrent.`
              : types.length === 0 ? 'Selection cleared. Pick individual files below.'
              : 'No files matched. Adjust the filters or select files below.'}
          </Text>
        </div>}
      </>}
      <section aria-label="Find files" {...stylex.props(styles.search)}>
        <TextInput ref={searchInput} label="Find files in this torrent" isLabelHidden placeholder="Find files" width="100%"
          value={search} hasClear onChange={value => { setSearch(value); setShown(PAGE_SIZE); }} />
        {editing && <MoreMenu label="Select files shown" alignment="end" isDisabled={busy || !visible.length}
          items={[
            {label: `Select shown (${visible.length})`, onClick: () => setEdits(current => chooseFiles(current, visible, true))},
            {label: `Deselect shown (${visible.length})`, onClick: () => setEdits(current => chooseFiles(current, visible, false))},
          ]} />}
      </section>
      {(search.trim() || visible.length < files.length) && <Text type="supporting" color="secondary" role="status">
        {visible.length} of {count} {search.trim() ? 'search results' : 'files'} shown{hiddenSelected > 0 ? ` · ${hiddenSelected} selected outside this list` : ''}
      </Text>}
      {shortcuts && <Text ref={hint} id={shortcutHint} as="p" type="supporting" color="secondary">
        Home to filters · End to actions
      </Text>}
      <ul ref={list} id={rowId} tabIndex={-1} aria-label="Torrent files" aria-describedby={shortcuts ? shortcutHint : undefined}
        {...stylex.props(styles.list)}>{visible.map(file => <li key={file.index} {...stylex.props(styles.file)}>
        <Divider />
        {editing ? <CheckboxInput label={file.path} description={fileProgressText(file, review, selected.has(file.index))}
          aria-keyshortcuts={shortcuts ? 'Home End' : undefined} onKeyDown={shortcuts ? jumpFromFile : undefined}
          value={selected.has(file.index)} isDisabled={busy} onChange={value => setEdits(current => chooseFiles(current, [file], value))} />
          : <div {...stylex.props(styles.fileRow)}>
            <div role="group" aria-labelledby={`${rowId}-name-${file.index}`} aria-describedby={`${rowId}-status-${file.index}`}
              {...stylex.props(styles.fileInfo)}>
              <Text as="p" display="block" type="label" weight="semibold" id={`${rowId}-name-${file.index}`}><BreakableAddress address={file.path} /></Text>
              <Text as="p" display="block" type="supporting" color="secondary" id={`${rowId}-status-${file.index}`}>{fileProgressText(file, false, file.selected)}</Text>
            </div>
            {canSkipFile(file) && data.review_required === false && <Button label="Skip" aria-label={`Skip ${file.path}`}
              variant="ghost" xstyle={styles.skip} aria-describedby={`${rowId}-status-${file.index}`} isDisabled={!fresh || busy || !!loadError || selected.size <= 1} isLoading={skipping === file.index}
              tooltip={selected.size <= 1 ? 'Keep at least one file selected' : 'Skip this file and keep the others'}
              onClick={() => void skip(file)} />}
          </div>}
      </li>)}</ul>
      {visible.length === 0 && <Text as="p" color="secondary">{files.length ? 'No files match your search.' : 'This torrent has no files.'}</Text>}
      {count > shown && <Button label="Show more" variant="ghost" onClick={() => setShown(n => n + PAGE_SIZE)} />}
    </VStack></LayoutContent>} footer={<LayoutFooter>
      <HStack gap={2} wrap="wrap" vAlign="center" hAlign="between">
      <div className={editing ? 'torrent-selection' : undefined}>
        <Text as="p" type="supporting" weight="semibold" hasTabularNumbers role="status" className="torrent-summary">
          {!fresh && !busy ? 'Waiting for updated file details…' :
            selected.size ? <>
              <span>
                {editing && <Check className="torrent-compact" size={18} aria-hidden />}
                {selected.size} of {files.length}<span className="torrent-detail"> selected</span>
              </span>
              <span className="torrent-total"><span className="torrent-separator"> · </span>{formatBytes(selectedBytes)}</span>
            </> : 'Select a file.'}
          {!editing && plan && <span><span className="torrent-separator"> · </span>{plan.completed} complete</span>}
        </Text>
        {editing && <>
          <Button label="Back to filters" variant="ghost" isDisabled={busy || conflict} onClick={returnToFilters}>
            <SlidersHorizontal className="torrent-filter-icon" size={20} aria-hidden /><span>Back to filters</span>
          </Button>
          <Button ref={viewFiles} label="View files" variant="ghost" aria-controls={rowId}
            onClick={() => focusInPicker(scroll.current, visible.length ? list.current : searchInput.current, hint.current)} />
        </>}
      </div>
      <HStack gap={2} hAlign="end" wrap="wrap" className="torrent-actions">
        {!editing && plan && <Button label="Finish completed files…" variant="secondary" isDisabled={!canFinish} onClick={event => {
          finishOrigin.current = event.currentTarget;
          setActionError(null);
          setConfirmation(plan);
        }} />}
        {!editing && !plan && <Button label="Close" variant="secondary" isDisabled={busy} onClick={onClose} />}
        {editing && <Button ref={primary} label={review ? 'Start download' : 'Save selection'} variant="primary" isDisabled={!canSave} isLoading={busy && !confirmation} onClick={() => void save()} />}
      </HStack>
    </HStack></LayoutFooter>} />
    <AlertDialog isOpen={!!replacement} title="Replace manual choices?"
      description={replacement?.size ? `Filter will select only the ${formatCount(replacement.size, 'matching file')} in this torrent.`
        : 'No files match. Filtering will clear your selection.'}
      cancelLabel="Keep choices" actionLabel="Replace" actionVariant="primary"
      onOpenChange={open => { if (!open) setReplacement(null); }} onAction={() => replacement && replaceSelection(replacement)} />
    <AlertDialog className="torrent-finish" isOpen={!!confirmation && !!plan} title="Finish completed files?" description={confirmation?.description ?? ''}
      cancelLabel="Keep downloading" actionLabel="Finish completed files" isActionLoading={busy}
      onOpenChange={open => { if (!open && !busy) setConfirmation(null); }} onAction={() => void finish()} />
  </>;
}
