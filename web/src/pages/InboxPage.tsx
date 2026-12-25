/**
 * Inbox: files that wait for a decision. Each row says why it waits (when
 * that adds something) and shows where it goes in a Library selector, with
 * the suggestion preselected; nothing moves until someone accepts, edits or
 * ignores it. Accept always sends the library the row shows, never a later
 * guess. Ignored files sit after the waiting ones under a closed disclosure,
 * with the same row and Accept.
 *
 * The list follows `inbox` and `libraries` events, so files that arrive or
 * are decided on another device, and suggestions re-pointed by a library
 * change, appear on their own. After a decision the row leaves the list, so
 * keyboard focus moves on to the next file's actions (or to the page).
 */
import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {AlertDialog} from '@astryxdesign/core/AlertDialog';
import {Banner} from '@astryxdesign/core/Banner';
import {Button} from '@astryxdesign/core/Button';
import {Collapsible} from '@astryxdesign/core/Collapsible';
import {Selector} from '@astryxdesign/core/Selector';
import {Text} from '@astryxdesign/core/Text';
import {HStack} from '@astryxdesign/core/Layout';
import {useToast} from '@astryxdesign/core/Toast';
import {Inbox} from 'lucide-react';
import {useEffect, useLayoutEffect, useRef, useState} from 'react';
import {ApiError, downloads as downloadsApi, inbox as inboxApi, libraries as librariesApi} from '../api/client';
import type {InboxDecision, ItemDetail} from '../api/types';
import {useLibraries} from '../app/LibrariesProvider';
import {useAuth} from '../auth/AuthProvider';
import {ListSkeleton} from '../components/downloads/ListSkeleton';
import {EmptyPanel} from '../components/EmptyPanel';
import {InboxRow} from '../components/inbox/InboxRow';
import {acceptDecision, inboxView, reviewBatch, sameReview, type BulkReview} from '../components/inbox/bulkReview';
import {fieldOfServerError, targetSelectorOptions, type MoveFieldErrors} from '../components/inbox/MoveFields';
import {
  baseName,
  resolveTarget,
  targetName,
  targetValue,
  type TargetValue,
} from '../components/inbox/places';
import {useInbox} from '../components/inbox/useInbox';
import {PageHeader} from '../components/PageHeader';
import {errorMessage} from '../lib/errors';
import {formatCount} from '../lib/format';

const styles = stylex.create({
  panel: {
    borderRadius: 'var(--radius-container)',
    backgroundColor: colorVars['--color-background-muted'],
    '--popcorn-control-well': 'var(--kozu-surface)',
    overflow: 'clip',
  },
  list: {
    margin: 0,
    padding: 0,
    listStyle: 'none',
  },
  banner: {
    marginBottom: 24,
  },
  ignored: {
    marginTop: 32,
  },
  ignoredBody: {
    paddingTop: 12,
  },
});

type Busy = {id: string; kind: 'accept' | 'ignore' | 'edit'} | {id: '*'; kind: 'all'};

const MAIN_ID = 'astryx-app-shell-main';
const NO_ERRORS: MoveFieldErrors = {};

export default function InboxPage() {
  const {isOwner} = useAuth();
  const showToast = useToast();
  const {libraries: listed, reload: reloadLibraries} = useLibraries();
  const libraries = listed ?? [];
  const {status, error, items, ignored, reload, removeItem} = useInbox();
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editError, setEditError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<MoveFieldErrors>({});
  const [busy, setBusy] = useState<Busy | null>(null);
  const [downloadFilter, setDownloadFilter] = useState('all');
  const [typeFilter, setTypeFilter] = useState('all');
  const [reviewFilter, setReviewFilter] = useState('all');
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [bulkTarget, setBulkTarget] = useState('rows');
  const [review, setReview] = useState<BulkReview | null>(null);
  const checking = useRef<AbortController | null>(null);
  const changed = useRef(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);
  const [downloadNames, setDownloadNames] = useState<Record<string, string>>({});
  useEffect(() => {
    const controller = new AbortController();
    void downloadsApi.list('all', 200, controller.signal).then(result => {
      setDownloadNames(Object.fromEntries(result.items.map(download => [download.id, download.name])));
    }).catch(() => undefined);
    return () => controller.abort();
  }, []);
  const [allProgress, setAllProgress] = useState<{done: number; total: number} | null>(null);
  /** What each row's selector shows, once the person changed it. */
  const [chosen, setChosen] = useState<Record<string, TargetValue | null>>({});
  /** Where keyboard focus goes once a decided row has left the list (null: the page). */
  const [focusNext, setFocusNext] = useState<{id: string | null} | null>(null);

  const resetFilters = (change: () => void) => { setSelected(new Set()); change(); };
  const options = {downloadFilter, typeFilter, reviewFilter, selected, chosen, bulkTarget, isOwner};
  const view = inboxView({items, ignored}, libraries, options);
  const {visibleItems, visibleIgnored, matching, selection, choicesOf, targetOf, ready, selectionReady} = view;
  const commonTargets = selection.length ? choicesOf(selection[0]!).filter(choice => selection.every(item => choicesOf(item).some(candidate => targetValue(candidate) === targetValue(choice)))) : [];
  const sourceIds = [...new Set([...items, ...ignored].map(item => item.source_download_id).filter((id): id is string => id !== null))];
  const count = items.length;
  const unchosen = review?.unchosen ?? 0;

  // A live update can also arrive while the final reads are in flight.
  useLayoutEffect(() => {
    if (!review) changed.current = false;
    else if (!changed.current && (!busy || checking.current)) {
      changed.current = (review.kind === 'trash' && !isOwner) || !sameReview(review, reviewBatch(review.kind, view));
    }
  });
  useLayoutEffect(() => () => checking.current?.abort(), []);

  const neighbourOf = (id: string): string | null => {
    const all = [...items, ...ignored];
    const index = all.findIndex(item => item.id === id);
    return (all[index + 1] ?? all[index - 1])?.id ?? null;
  };

  const decide = async (id: string, decision: InboxDecision) => {
    await inboxApi.decide(id, decision);
    removeItem(id);
    setSelected(current => new Set([...current].filter(value => value !== id)));
  };

  // Focus left on a removed row (or nowhere) moves to the next file's actions.
  useEffect(() => {
    if (!focusNext) return;
    const timer = window.setTimeout(() => {
      setFocusNext(null);
      const active = document.activeElement;
      if (active && active !== document.body && document.contains(active)) return;
      const target = focusNext.id
        ? document.querySelector<HTMLElement>(`[data-inbox-id="${CSS.escape(focusNext.id)}"] [data-inbox-actions] button`)
        : null;
      (target ?? document.getElementById(MAIN_ID))?.focus({preventScroll: !target});
    }, 0);
    return () => window.clearTimeout(timer);
  }, [focusNext, items]);

  const accept = async (item: ItemDetail, value: TargetValue) => {
    const target = resolveTarget(value, libraries);
    if (!target) return;
    setBusy({id: item.id, kind: 'accept'});
    const next = neighbourOf(item.id);
    try {
      await decide(item.id, acceptDecision(target));
      setFocusNext({id: next});
      showToast({body: `Moved to ${targetName(target)}.`});
    } catch (cause) {
      showToast({body: errorMessage(cause, `${baseName(item.rel_path)} did not move. Try again.`), type: 'error'});
      // A target that changed meanwhile (a claim moved, a library was hidden): show what is true now.
      if (cause instanceof ApiError && (cause.code === 'conflict' || cause.code === 'not_found')) reload();
    } finally {
      setBusy(null);
    }
  };

  const ignore = async (item: ItemDetail) => {
    setBusy({id: item.id, kind: 'ignore'});
    const next = neighbourOf(item.id);
    try {
      await decide(item.id, {action: 'ignore'});
      setFocusNext({id: next});
      showToast({body: `Ignored. ${baseName(item.rel_path)} stays where it is.`});
      reload();
    } catch (cause) {
      showToast({body: errorMessage(cause, 'That did not work. Try again.'), type: 'error'});
    } finally {
      setBusy(null);
    }
  };

  const submitEdit = async (item: ItemDetail, decision: InboxDecision, destination: string, value: TargetValue) => {
    setBusy({id: item.id, kind: 'edit'});
    setEditError(null);
    setFieldErrors({});
    setChosen(current => ({...current, [item.id]: value}));
    const next = neighbourOf(item.id);
    try {
      await decide(item.id, decision);
      setEditingId(null);
      setFocusNext({id: next});
      showToast({body: `Moved to ${destination}.`});
    } catch (cause) {
      const field = cause instanceof ApiError ? fieldOfServerError(cause.field) : null;
      const message = errorMessage(cause, 'The file did not move. Check the details and try again.');
      if (field) setFieldErrors({[field]: message});
      else setEditError(message);
    } finally {
      setBusy(null);
    }
  };

  const trashSelected = async (ids: string[]) => {
    setDeleteError(null);
    const completed: string[] = [];
    const failed: string[] = [];
    try {
      for (let start = 0; start < ids.length; start += 500) {
        const result = await inboxApi.trash(ids.slice(start, start + 500));
        completed.push(...result.completed);
        result.completed.forEach(removeItem);
        failed.push(...result.failed.map(f => f.message));
      }
      if (failed.length) setDeleteError(`${failed.length} files stayed in Inbox. ${failed.slice(0, 3).join(' ')}`);
    } catch (e) { setDeleteError(errorMessage(e, 'Deletion was interrupted. Refresh before trying again.')); }
    finally {
      setSelected(current => new Set([...current].filter(id => !completed.includes(id))));
      if (completed.length) showToast({body: `${completed.length} files moved to Trash.`});
    }
  };

  const acceptAll = async (targets: BulkReview['moves']) => {
    setAllProgress({done: 0, total: targets.length});
    let moved = 0;
    let failed = 0;
    for (const {id, decision} of targets) {
      try {
        await decide(id, decision);
        moved += 1;
      } catch {
        failed += 1;
      }
      setAllProgress({done: moved + failed, total: targets.length});
    }
    setAllProgress(null);
    const attempted = new Set(targets.map(target => target.id));
    setFocusNext({id: matching.find(item => !attempted.has(item.id))?.id ?? null});
    if (failed === 0) {
      showToast({body: `${formatCount(moved, 'file')} moved to the places shown.`});
    } else {
      showToast({
        body: `${formatCount(moved, 'file')} moved. ${formatCount(failed, 'file')} did not move and ${failed === 1 ? 'is' : 'are'} still here.`,
        type: 'error',
      });
      reload();
    }
  };

  const stillCurrent = async (review: BulkReview, signal: AbortSignal) => {
    const trash = review.kind === 'trash';
    try {
      // Count events alone cannot reveal a replacement or a renamed destination.
      const [fresh, destinations] = await Promise.all([
        inboxApi.list(signal),
        trash ? {libraries} : librariesApi.list(signal),
      ]);
      if (signal.aborted) return false;
      const latest = inboxView(fresh, destinations.libraries, options);
      if (changed.current || !sameReview(review, reviewBatch(review.kind, latest))) {
        showToast({type: 'error', body: 'Inbox changed. Nothing moved. Review the files and confirm again.'});
        reload();
        if (!trash) void reloadLibraries();
        return false;
      }
      return true;
    } catch {
      if (!signal.aborted) {
        showToast({type: 'error', body: 'Could not check Inbox. Nothing moved. Check your connection and try again.'});
      }
      return false;
    }
  };

  const confirmBatch = async () => {
    if (!review || busy || checking.current) return;
    const controller = new AbortController();
    checking.current = controller;
    setBusy({id: '*', kind: 'all'});
    try {
      if (!(await stillCurrent(review, controller.signal))) return;
      checking.current = null;
      if (review.kind === 'trash') await trashSelected([...review.files.keys()]);
      else await acceptAll(review.moves);
    } finally {
      checking.current = null;
      setReview(null);
      setBusy(null);
    }
  };

  const closeReview = (open: boolean) => {
    if (!open && !busy) setReview(null);
  };

  const subtitle =
    status === 'ready' && visibleItems.length > 0
      ? `${count === 1 ? 'One file needs' : `${formatCount(count, 'file')} need`} a decision. Nothing moves until you choose.`
      : 'Files PopcornStash is not sure about wait here until you choose where they go.';

  const renderRow = (item: ItemDetail, index: number, isIgnored: boolean) => (
    <li key={item.id}>
      <InboxRow
        item={item}
        selected={selected.has(item.id)}
        onSelect={checked => setSelected(current => { const next = new Set(current); if (checked) next.add(item.id); else next.delete(item.id); return next; })}
        libraries={libraries}
        choices={choicesOf(item)}
        target={targetOf(item)}
        onTargetChange={(row, value) => setChosen(current => ({...current, [row.id]: value}))}
        isOwner={isOwner}
        isNext={!isIgnored && index === 0}
        isIgnored={isIgnored}
        isEditing={editingId === item.id}
        busy={busy && busy.id === item.id && busy.kind !== 'all' ? busy.kind : null}
        error={editingId === item.id ? editError : null}
        fieldErrors={editingId === item.id ? fieldErrors : NO_ERRORS}
        onClearServerErrors={() => {
          if (Object.keys(fieldErrors).length) setFieldErrors(NO_ERRORS);
        }}
        isLocked={busy !== null}
        onAccept={(row, value) => void accept(row, value)}
        onIgnore={row => void ignore(row)}
        onEdit={row => {
          setEditError(null);
          setFieldErrors({});
          setEditingId(row ? row.id : null);
        }}
        onSubmitEdit={(row, decision, destination, value) => void submitEdit(row, decision, destination, value)}
      />
    </li>
  );

  return (
    <>
      <PageHeader
        title="Inbox"
        subtitle={subtitle}
        actions={<HStack gap={2} wrap="wrap">
          {isOwner ? <Button label="Clean files" variant="secondary" href="/clean?folder=Inbox" /> : null}
          {ready.length >= 2 && status === 'ready' ? (
            <Button
              label="Accept all suggestions"
              variant="secondary"
              isDisabled={busy !== null}
              onClick={() => setReview(reviewBatch('all', view))}
            />
          ) : null}
        </HStack>}
      />

      {status === 'ready' && items.length + ignored.length > 0 ? (
        <HStack gap={3} wrap="wrap" vAlign="end" paddingBlock={4}>
          <Selector label="Download" value={downloadFilter} options={[
            {value: 'all', label: 'Every download'}, {value: 'none', label: 'Uploads and copied files'},
            ...sourceIds.map((id, index) => ({value: id, label: downloadNames[id] ?? `Download ${index + 1}`})),
          ]} onChange={value => resetFilters(() => setDownloadFilter(value))} />
          <Selector label="File type" value={typeFilter} options={[
            {value: 'all', label: 'Every file type'}, {value: 'video', label: 'Videos'}, {value: 'photo', label: 'Images'},
            {value: 'subtitle', label: 'Subtitles'}, {value: 'audio', label: 'Audio'}, {value: 'other', label: 'Other files'},
          ]} onChange={value => resetFilters(() => setTypeFilter(value))} />
          <Selector label="Review" value={reviewFilter} options={[{value: 'waiting', label: 'Waiting'}, {value: 'ignored', label: 'Ignored'}, {value: 'all', label: 'Waiting and ignored'}]} onChange={value => resetFilters(() => setReviewFilter(value))} />
          <Button label={`Select matching (${matching.length})`} variant="secondary" isDisabled={busy !== null || matching.length === 0} onClick={() => setSelected(new Set(matching.map(item => item.id)))} />
          {selection.length ? <>
            <Selector label="Import selected to" value={bulkTarget} options={[{value: 'rows', label: 'Each file’s chosen library'}, ...targetSelectorOptions(commonTargets)]} onChange={setBulkTarget} isDisabled={busy !== null} />
            <Button label={`Import selected (${selectionReady.length})`} variant="primary" isDisabled={busy !== null || selectionReady.length === 0} onClick={() => setReview(reviewBatch('selected', view))} />
            {isOwner ? <Button label={`Delete selected (${selection.length})`} variant="destructive" isDisabled={busy !== null} onClick={() => setReview(reviewBatch('trash', view))} /> : null}
            <Button label="Clear selection" variant="ghost" isDisabled={busy !== null} onClick={() => setSelected(new Set())} />
            {selectionReady.length < selection.length ? <Text type="supporting">{selection.length - selectionReady.length} need a compatible library or episode details.</Text> : null}
          </> : null}
          {isOwner ? <Text type="supporting" color="secondary">Unindexed subtitles, artwork and instructions are in Clean files.</Text> : null}
        </HStack>
      ) : null}
      {status === 'ready' && items.length + ignored.length > 0 && matching.length === 0 ? <Text as="p">No files match these filters.</Text> : null}
      {deleteError ? <Banner status="error" title="Some files stayed in Inbox" description={deleteError} collapsible={false} endContent={<Button label="Refresh" variant="secondary" onClick={() => { setDeleteError(null); reload(); }} />} /> : null}
      {status === 'error' ? (
        <Banner
          status="error"
          title="Inbox could not be loaded"
          description={error ?? 'PopcornStash did not answer. Check the connection and try again.'}
          collapsible={false}
          endContent={<Button label="Try again" variant="secondary" onClick={reload} />}
          xstyle={styles.banner}
        />
      ) : null}

      {status === 'loading' ? (
        <div {...stylex.props(styles.panel)}>
          <ListSkeleton label="Loading Inbox" rows={3} thumb="frame" />
        </div>
      ) : null}

      {status === 'ready' && count === 0 && ignored.length === 0 ? (
        <EmptyPanel
          title="Nothing needs a decision"
          description="Everything new was sorted on its own."
          icon={<Inbox size={28} strokeWidth={1.5} />}
        />
      ) : null}

      {status === 'ready' && visibleItems.length > 0 ? (
        <div {...stylex.props(styles.panel)}>
          <ul {...stylex.props(styles.list)} aria-label="Files waiting for a decision">
            {visibleItems.map((item, index) => renderRow(item, index, false))}
          </ul>
        </div>
      ) : null}

      {status === 'ready' && visibleIgnored.length > 0 ? (
        <Collapsible
          trigger={<Text weight="semibold">{`Left where they are (${visibleIgnored.length})`}</Text>}
          key={reviewFilter}
          defaultIsOpen={reviewFilter === 'ignored'}
          chevronPosition="start"
          xstyle={styles.ignored}>
          <div {...stylex.props(styles.ignoredBody)}>
            <div {...stylex.props(styles.panel)}>
              <ul {...stylex.props(styles.list)} aria-label="Ignored files">
                {visibleIgnored.map((item, index) => renderRow(item, index, true))}
              </ul>
            </div>
          </div>
        </Collapsible>
      ) : null}

      <AlertDialog isOpen={review?.kind === 'trash'} onOpenChange={closeReview} title={`Delete ${review?.files.size ?? 0} selected files?`}
        description="Selected files move to Trash and leave Inbox. Owners can restore them from Settings. Unselected files stay."
        actionLabel="Move to Trash" isActionLoading={busy?.kind === 'all'} onAction={() => void confirmBatch()} />
      <AlertDialog
        isOpen={review?.kind === 'selected'}
        onOpenChange={closeReview}
        title={`Import ${review?.moves.length ?? 0} selected files?`}
        description={allProgress ? `Moving ${allProgress.done} of ${allProgress.total}…` : 'Only the selected files with a compatible destination and complete details will move. Unselected files stay here.'}
        actionLabel="Import selected"
        actionVariant="primary"
        isActionLoading={busy?.kind === 'all'}
        onAction={() => void confirmBatch()}
      />
      <AlertDialog
        isOpen={review?.kind === 'all'}
        onOpenChange={closeReview}
        title={`Accept all ${review?.moves.length ?? 0} suggestions?`}
        description={
          allProgress
            ? `Moving ${allProgress.done + 1 > allProgress.total ? allProgress.total : allProgress.done + 1} of ${allProgress.total}…`
            : [
                'Each file moves to the library shown in its row.',
                unchosen > 0 ? `Choose a library for ${formatCount(unchosen, 'file')}.` : null,
              ]
                .filter(Boolean)
                .join(' ')
        }
        actionLabel="Accept all"
        actionVariant="primary"
        isActionLoading={busy?.kind === 'all'}
        onAction={() => void confirmBatch()}
      />
    </>
  );
}
