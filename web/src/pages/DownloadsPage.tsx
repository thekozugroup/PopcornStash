/**
 * Downloads: everything on its way into the library.
 *
 * Top: one field for a web link or magnet (the primary action), plus upload
 * and .torrent pickers, and the VPN line when torrents are affected. Then
 * In progress (torrents, web downloads and browser uploads together, live
 * from `download` events and the upload queue) and Finished (where each
 * download's files went). Drops and shares arrive via a one-use token.
 */
import {SuccessMessage} from '../components/SuccessMessage';
import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {AlertDialog} from '@astryxdesign/core/AlertDialog';
import {Banner} from '@astryxdesign/core/Banner';
import {Button} from '@astryxdesign/core/Button';
import {Heading} from '@astryxdesign/core/Heading';
import {Text} from '@astryxdesign/core/Text';
import {ToggleButton} from '@astryxdesign/core/ToggleButton';
import {useAppShellMobile} from '@astryxdesign/core/AppShell';
import {Check, Layers} from 'lucide-react';
import {useToast} from '@astryxdesign/core/Toast';
import {useCallback, useEffect, useMemo, useRef, useState, type ReactNode} from 'react';
import {useBlocker, useLocation, useSearchParams} from 'react-router';
import {ApiError, downloads as downloadsApi, type DownloadSession} from '../api/client';
import type {Download, Library} from '../api/types';
import {useLibraries} from '../app/LibrariesProvider';
import {useAuth} from '../auth/AuthProvider';
import {AddPanel} from '../components/downloads/AddPanel';
import {TorrentFilesDialog} from '../components/downloads/TorrentFilesDialog';
import {DownloadRow} from '../components/downloads/DownloadRow';
import {dismissDownloadDialog, restoreDownloadFocus} from '../components/downloads/downloadDialog';
import {DownloadsEmpty} from '../components/downloads/DownloadsEmpty';
import {canRetry, downloadActionError, isActive} from '../components/downloads/downloadText';
import {FinishedRow} from '../components/downloads/FinishedRow';
import {ListSkeleton} from '../components/downloads/ListSkeleton';
import {RemoveDownloadDialog} from '../components/downloads/RemoveDownloadDialog';
import {rowStyles} from '../components/downloads/TransferRow';
import {useDownloadItems} from '../components/downloads/useDownloadItems';
import {useDownloads} from '../components/downloads/useDownloads';
import {PageHeader} from '../components/PageHeader';
import {StatusTag} from '../components/StatusTag';
import {showsProtectedStatus} from '../lib/vpn';
import {sameSession, useFileHandoff} from '../components/uploads/fileHandoff';
import {releaseSharedCopy, sharedRecordOf} from '../components/uploads/sharedFiles';
import {UploadRow} from '../components/uploads/UploadRow';
import {
  addFiles,
  cancelUpload,
  onAlreadyComplete,
  onUploaded,
  restoreInterrupted,
  useUploadQueue,
  type UploadEntry,
} from '../components/uploads/uploadQueue';
import {useVpnStatus} from '../hooks/useVpnStatus';
import {errorMessage} from '../lib/errors';
import {formatCount} from '../lib/format';

const TORRENT_MAX_BYTES = 10 * 1024 * 1024;
const FINISHED_PAGE = 15;

const styles = stylex.create({
  sections: {
    display: 'flex',
    flexDirection: 'column',
    gap: 40,
  },
  section: {
    display: 'flex',
    flexDirection: 'column',
    gap: 12,
    minWidth: 0,
  },
  sectionHeader: {
    containerType: 'inline-size',
    display: 'flex',
    alignItems: 'center',
    flexWrap: 'wrap',
    overflowWrap: 'anywhere',
    columnGap: 12,
    rowGap: 0,
  },
  count: {
    fontVariantNumeric: 'tabular-nums',
  },
  layoutOptions: {marginInlineStart: 'auto', minWidth: 0, maxWidth: '100%'},
  headerAction: {height: 'auto', minHeight: 'var(--kozu-touch-target)', whiteSpace: 'normal'},
  group: {
    paddingBlock: 12,
  },
  groupHeading: {paddingBlock: 8, paddingInline: 16, overflowWrap: 'anywhere'},
  panel: {
    containerType: 'inline-size',
    borderRadius: 'var(--radius-container)',
    backgroundColor: colorVars['--color-background-muted'],
    overflow: 'clip',
  },
  quiet: {
    paddingBlock: 20,
    paddingInline: {default: 20, '@media (max-width: 559px)': 16},
    lineHeight: 1.6,
  },
  more: {
    display: 'flex',
    justifyContent: 'center',
    paddingBlock: 12,
  },
});

function isTorrentFile(file: File): boolean {
  return file.name.toLowerCase().endsWith('.torrent');
}

function byNewest(a: Download, b: Download): number {
  return b.created_at - a.created_at;
}

function byFinished(a: Download, b: Download): number {
  return (b.completed_at ?? b.created_at) - (a.completed_at ?? a.created_at);
}

interface TransferEntry {
  key: string;
  libraryId?: string | null;
  row: ReactNode;
}

function TransferList({entries, libraries, grouped, label}: {
  entries: TransferEntry[];
  libraries: Library[];
  grouped: boolean;
  label: string;
}) {
  const rows = (items: TransferEntry[], labelledBy?: string) =>
    <ul {...stylex.props(rowStyles.list)} aria-labelledby={labelledBy}>
      {items.map(entry => <li key={entry.key}>{entry.row}</li>)}
    </ul>;
  if (!grouped) return rows(entries, label);

  const names = new Map(libraries.map(library => [library.id, library.name]));
  const groups = new Map<string | null, TransferEntry[]>();
  for (const entry of entries) {
    const key = entry.libraryId ? (names.has(entry.libraryId) ? entry.libraryId : '') : null;
    const group = groups.get(key);
    if (group) group.push(entry);
    else groups.set(key, [entry]);
  }
  const order = [...names.keys(), null, ''];
  return order.map((key, index) => {
    const list = groups.get(key);
    if (!list?.length) return null;
    const heading = `${label}-library-${index}`;
    return <div key={heading} {...stylex.props(styles.group)}>
      <Text as="h3" type="label" id={heading} weight="semibold" xstyle={styles.groupHeading}>
        {key === null ? 'Automatic sorting' : names.get(key) ?? 'Library unavailable'}
      </Text>
      {rows(list, heading)}
    </div>;
  });
}

export default function DownloadsPage() {
  const {isOwner, user, downloadSession} = useAuth();
  const userId = user?.id ?? null;
  const location = useLocation();
  const [params, setParams] = useSearchParams();
  const grouped = params.get('group') === 'library';
  const {libraries} = useLibraries();
  const handoff = useFileHandoff();
  const showToast = useToast();
  const vpn = useVpnStatus();
  const {isMobile} = useAppShellMobile();
  const data = useDownloads();
  const {upsert, remove: removeLocal} = data;
  const queue = useUploadQueue();
  const uploadInputRef = useRef<HTMLInputElement | null>(null);
  const linkInputRef = useRef<HTMLInputElement>(null);

  const [filesTargetId, setFilesTargetId] = useState<string | null>(null);
  const filesTarget = data.items.find(item => item.id === filesTargetId && isActive(item));
  const [libraryId, setLibraryId] = useState('');
  const [removeTarget, setRemoveTarget] = useState<Download | null>(null);
  const [cancelTarget, setCancelTarget] = useState<UploadEntry | null>(null);
  const [isCancelling, setIsCancelling] = useState(false);
  const [retrying, setRetrying] = useState<ReadonlySet<string>>(new Set());
  const [isAddingTorrents, setIsAddingTorrents] = useState(false);
  const [finishedShown, setFinishedShown] = useState(FINISHED_PAGE);
  const origin = useRef<HTMLElement | null>(null);
  const progressHeading = useRef<HTMLHeadingElement>(null);
  const dialogOpen = !!(filesTarget || removeTarget || cancelTarget);
  const blocker = useBlocker(({historyAction}) => dialogOpen && historyAction === 'POP');
  useEffect(() => {
    if (blocker.state !== 'blocked') return;
    blocker.reset();
    const dialog = document.querySelector<HTMLDialogElement>('dialog[data-download-dialog][open]');
    if (dialog) dismissDownloadDialog(dialog);
  }, [blocker]);

  // A live update can finish or remove the torrent while its dialog is open.
  if (filesTargetId && !filesTarget) setFilesTargetId(null);
  useEffect(() => {
    if (dialogOpen || !origin.current) return;
    restoreDownloadFocus(origin.current, progressHeading.current ?? linkInputRef.current);
    origin.current = null;
  }, [dialogOpen]);

  const openFiles = useCallback((download: Download, trigger: HTMLButtonElement | null) => {
    origin.current = trigger ?? progressHeading.current ?? linkInputRef.current;
    setFilesTargetId(download.id);
  }, []);
  const openRemove = (download: Download, trigger: HTMLButtonElement | null) => {
    origin.current = trigger ?? progressHeading.current;
    setRemoveTarget(download);
  };

  const active = useMemo(() => {
    const local = new Set(queue.map(entry => entry.uploadId));
    return data.items.filter(item => isActive(item) && (item.kind !== 'upload' || !local.has(item.id))).sort(byNewest);
  }, [data.items, queue]);
  const finished = useMemo(() => data.items.filter(item => !isActive(item)).sort(byFinished), [data.items]);
  const items = useDownloadItems(finished);

  const toastError = useCallback(
    (message: string) => showToast({body: message, type: 'error'}),
    [showToast],
  );

  // Interrupted uploads from an earlier visit, and finished uploads joining the list.
  useEffect(() => {
    if (userId) restoreInterrupted(userId);
    return onUploaded(download => upsert(download));
  }, [upsert, userId]);

  const addTorrents = useCallback(
    async (files: File[], session: DownloadSession | null, destination: string, trigger: HTMLButtonElement | null) => {
      if (!session) return;
      setIsAddingTorrents(true);
      let added = 0;
      try {
        for (const file of files) {
          if (!sameSession(session, downloadSession())) return;
          const shared = sharedRecordOf(file);
          if (shared && shared.userId !== session.userId) return;
          if (file.size > TORRENT_MAX_BYTES) {
            toastError(`${file.name} is larger than 10 MB, so it is not a .torrent file PopcornStash can read.`);
            continue;
          }
          try {
            const next = await downloadsApi.addTorrent(file, session, destination || undefined);
            if (!sameSession(session, downloadSession())) return;
            if (shared) void releaseSharedCopy(shared);
            upsert(next);
            if (added === 0) openFiles(next, trigger);
            added += 1;
          } catch (error) {
            if (!sameSession(session, downloadSession())) return;
            if (error instanceof ApiError && (error.status === 401 || error.field === 'expected_user_id')) {
              toastError(error.message);
              return;
            }
            const fallback =
              error instanceof ApiError && error.code === 'vpn_unavailable'
                ? 'Torrents are turned off on this server. Web links and uploads still work.'
                : `${file.name} could not be added.`;
            toastError(errorMessage(error, fallback));
          }
        }
      } finally {
        setIsAddingTorrents(false);
      }
      if (added > 0) showToast({body: added === 1 ? 'Torrent added.' : `${formatCount(added, 'torrent')} added.`});
    },
    [showToast, toastError, upsert, openFiles, downloadSession],
  );

  const handleFiles = useCallback(
    (files: File[], session: DownloadSession | null, destination = libraryId, trigger: HTMLButtonElement | null = null) => {
      if (!session || !sameSession(session, downloadSession())) return;
      const torrents = files.filter(isTorrentFile);
      const others = files.filter(file => !isTorrentFile(file));
      if (others.length > 0) {
        const result = addFiles(others, session.userId, destination || undefined);
        const messages: string[] = [];
        if (result.started > 0) {
          messages.push(`Uploading ${formatCount(result.started, 'file')}.`);
        }
        if (result.resumed > 0) {
          messages.push(
            result.resumed === 1
              ? 'One upload continues from where it stopped.'
              : `${formatCount(result.resumed, 'upload')} continue from where they stopped.`,
          );
        }
        if (result.duplicates > 0) {
          messages.push(
            result.duplicates === 1 ? 'One file was already uploading.' : `${formatCount(result.duplicates, 'file')} were already uploading.`,
          );
        }
        if (messages.length > 0) showToast({body: messages.join(' ')});
      }
      if (torrents.length > 0) void addTorrents(torrents, session, destination, trigger);
    },
    [addTorrents, showToast, downloadSession, libraryId],
  );

  useEffect(() => handoff.receive(location.state, downloadSession, handleFiles),
    [handoff, location.state, downloadSession, handleFiles]);

  const retry = async (download: Download) => {
    const session = downloadSession();
    if (!session || !canRetry(download) || retrying.has(download.id)) return;
    setRetrying(current => new Set(current).add(download.id));
    try {
      const resumed = await downloadsApi.resume(download.id);
      if (!session.signal.aborted) upsert(resumed);
    } catch (error) {
      if (session.signal.aborted) return;
      // HTTP resumes in place. A missing row or an unrelated conflict must never create a duplicate.
      const readd = download.kind === 'torrent' && error instanceof ApiError && error.status === 409
        && error.message === 'This download cannot be resumed. Add it again.';
      if (!readd) {
        toastError(downloadActionError('restart', error));
      } else {
        // The server cannot restart this one in place: add the same link again.
        try {
          const next = await downloadsApi.create({url: download.source, ...(download.library_id ? {library_id: download.library_id} : {})}, session);
          if (session.signal.aborted) return;
          upsert(next);
          if (next.id === download.id) return;
          try {
            await downloadsApi.remove(download.id, false);
            removeLocal(download.id);
          } catch (removeError) {
            if (removeError instanceof ApiError && removeError.status === 404) removeLocal(download.id);
            else toastError('Added again. Couldn’t remove the previous entry.');
          }
        } catch (second) {
          if (!session.signal.aborted) toastError(downloadActionError('restart', second));
        }
      }
    } finally {
      setRetrying(current => {
        const next = new Set(current);
        next.delete(download.id);
        return next;
      });
    }
  };

  // A cancellation or recovery can reveal completion without returning a Download.
  const {reload} = data;
  useEffect(() => onAlreadyComplete(() => {
    showToast({body: 'Upload already finished.'});
    reload();
  }), [reload, showToast]);

  const confirmCancelUpload = async () => {
    if (!cancelTarget) return;
    setIsCancelling(true);
    try {
      const result = await cancelUpload(cancelTarget.key);
      if (result === 'publishing') {
        showToast({body: 'The server is already saving this upload. Check its status in Downloads.'});
      } else if (result === 'unconfirmed') {
        toastError('Could not confirm cancellation. Check Finished before uploading again.');
        reload();
      } else if (result === 'stopped') {
        showToast({body: 'Upload stopped in this browser.'});
      }
    } finally {
      setIsCancelling(false);
      setCancelTarget(null);
    }
  };

  const inProgressCount = active.length + queue.length;
  const hasAnything = inProgressCount > 0 || finished.length > 0;
  const isReady = data.status === 'ready';
  const visibleFinished = finished.slice(0, finishedShown);

  return (
    <>
      <PageHeader
        title="Downloads"
        status={isMobile && showsProtectedStatus(vpn.status, vpn.isUnavailable, data.status === 'error') ? (
          <StatusTag tone="connected" wrap>VPN protected</StatusTag>
        ) : null}
      />

      {filesTarget && <TorrentFilesDialog
        key={filesTarget.id}
        download={filesTarget}
        onClose={() => setFilesTargetId(null)}
        onSaved={(message, updated) => {
          if (updated) upsert(updated);
          else data.reload();
          showToast({body: <SuccessMessage>{message}</SuccessMessage>});
        }}
      />}
      <AddPanel
        libraryId={libraryId} onLibrary={setLibraryId}
        isOwner={isOwner}
        vpnStatus={vpn.status}
        vpnUnavailable={vpn.isUnavailable}
        isServerQuiet={data.status === 'error'}
        uploadInputRef={uploadInputRef}
        linkInputRef={linkInputRef}
        isAddingTorrents={isAddingTorrents}
        onAdded={(download, trigger) => {
          upsert(download);
          if (download.kind === 'torrent') openFiles(download, trigger);
          showToast({body: <SuccessMessage>Added {download.name}.</SuccessMessage>});
        }}
        onPickFiles={(files, trigger) => handleFiles(files, downloadSession(), libraryId, trigger)}
        onPickTorrents={(files, trigger) => void addTorrents(files, downloadSession(), libraryId, trigger)}
      />

      <div {...stylex.props(styles.sections)}>
        {data.status === 'error' ? (
          <Banner
            status="error"
            title="Downloads could not be loaded"
            description={data.error ?? 'PopcornStash did not answer. Check the connection and try again.'}
            collapsible={false}
            endContent={<Button label="Try again" variant="secondary" onClick={data.reload} />}
          />
        ) : null}

        {isReady && !hasAnything ? <DownloadsEmpty isOwner={isOwner} /> : null}

        {data.status === 'loading' || inProgressCount > 0 || (isReady && hasAnything) ? (
          <section aria-labelledby="in-progress-title" {...stylex.props(styles.section)}>
            <div {...stylex.props(styles.sectionHeader)}>
              <Heading ref={progressHeading} tabIndex={-1} level={2} id="in-progress-title">
                In progress
              </Heading>
              {inProgressCount > 0 ? (
                <Text type="supporting" color="secondary" xstyle={styles.count}>
                  {inProgressCount}
                </Text>
              ) : null}
              {hasAnything ? <div {...stylex.props(styles.layoutOptions)}>
                <ToggleButton xstyle={styles.headerAction} className="popcorn-filter" label="Group by library" aria-label="Group by library" icon={grouped ? <Check size={16} strokeWidth={2.25} aria-hidden="true" /> : <Layers size={16} aria-hidden="true" />} isPressed={grouped}
                  onPressedChange={pressed => setParams(current => {
                    const next = new URLSearchParams(current);
                    if (pressed) next.set('group', 'library');
                    else next.delete('group');
                    return next;
                  }, {replace: true, preventScrollReset: true})}>Group by library</ToggleButton>
              </div> : null}
            </div>
            <div {...stylex.props(styles.panel)}>
              {inProgressCount > 0 ? (
                <TransferList grouped={grouped} libraries={libraries ?? []} label="in-progress-title" entries={[
                  ...queue.map(entry => ({
                    key: `upload-${entry.key}`, libraryId: entry.libraryId,
                    row: <UploadRow entry={entry} onChooseAgain={() => uploadInputRef.current?.click()} onCancel={item => {
                      origin.current = document.activeElement instanceof HTMLButtonElement ? document.activeElement : progressHeading.current;
                      setCancelTarget(item);
                    }} />,
                  })),
                  ...active.map(download => ({
                    key: download.id, libraryId: download.library_id,
                    row: <DownloadRow onFiles={openFiles} download={download} onChanged={upsert} onRemove={openRemove} onError={toastError} />,
                  })),
                ]} />
              ) : data.status === 'loading' ? (
                <ListSkeleton label="Loading downloads" rows={3} />
              ) : (
                <Text as="p" display="block" color="secondary" xstyle={styles.quiet}>
                  Nothing is downloading right now. Paste a link above or drop files anywhere to start.
                </Text>
              )}
            </div>
          </section>
        ) : null}

        {isReady && (finished.length > 0 || isOwner) ? (
          <section aria-labelledby="finished-title" {...stylex.props(styles.section)}>
            <div {...stylex.props(styles.sectionHeader)}>
              <Heading level={2} id="finished-title">
                Finished
              </Heading>
              <Text type="supporting" color="secondary" xstyle={styles.count}>
                {finished.length}
              </Text>
              {isOwner ? <div {...stylex.props(styles.layoutOptions)}>
                <Button xstyle={styles.headerAction} label="Clean completed files" variant="ghost" href="/clean?folder=Downloads%2FCompleted" />
              </div> : null}
            </div>
            {finished.length > 0 ? (
              <div {...stylex.props(styles.panel)}>
                <TransferList grouped={grouped} libraries={libraries ?? []} label="finished-title" entries={visibleFinished.map(download => ({
                  key: download.id, libraryId: download.library_id,
                  row: <FinishedRow download={download} items={items} isOwner={isOwner} isRetrying={retrying.has(download.id)}
                    onRetry={item => void retry(item)} onUploadAgain={() => uploadInputRef.current?.click()} onRemove={openRemove} />,
                }))} />
                {finished.length > visibleFinished.length ? (
                  <div {...stylex.props(styles.more)}>
                    <Button
                      label={`Show ${Math.min(FINISHED_PAGE, finished.length - visibleFinished.length)} more`}
                      variant="ghost"
                      onClick={() => setFinishedShown(shown => shown + FINISHED_PAGE)}
                    />
                  </div>
                ) : null}
              </div>
            ) : null}
          </section>
        ) : null}
      </div>

      <RemoveDownloadDialog
        download={removeTarget}
        onClose={() => setRemoveTarget(null)}
        onRemoved={download => {
          removeLocal(download.id);
          showToast({body: 'Download removed.'});
        }}
      />
      <AlertDialog
        data-download-dialog
        isOpen={cancelTarget !== null}
        onOpenChange={open => {
          if (!open && !isCancelling) setCancelTarget(null);
        }}
        title={cancelTarget?.state === 'interrupted' ? 'Discard this upload?' : 'Cancel this upload?'}
        description={`Stop uploading ${cancelTarget?.name ?? 'this file'} and ask the server to discard any partial upload. Finished files stay on the server.`}
        actionLabel={cancelTarget?.state === 'interrupted' ? 'Discard upload' : 'Cancel upload'}
        cancelLabel="Keep it"
        actionVariant="primary"
        isActionLoading={isCancelling}
        onAction={() => void confirmCancelUpload()}
      />
    </>
  );
}
