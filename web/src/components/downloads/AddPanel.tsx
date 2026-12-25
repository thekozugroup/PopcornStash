/**
 * The top of Downloads: one field for a web link or magnet with the primary
 * Add action, then the two other ways in (upload files, add a .torrent
 * file), then the VPN line when torrents are affected.
 *
 * The field says what it recognised while the person types: a magnet link,
 * a link to a .torrent file or a web link. Other schemes are turned down in
 * one plain sentence.
 */
import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {Button} from '@astryxdesign/core/Button';
import {Text} from '@astryxdesign/core/Text';
import {TextInput} from '@astryxdesign/core/TextInput';
import {CircleAlert, FileUp, Globe, Link2, Magnet, Upload, type LucideIcon} from 'lucide-react';
import {useRef, useState, type ChangeEvent, type FormEvent, type RefObject} from 'react';
import {ApiError, downloads as downloadsApi} from '../../api/client';
import type {Download, VpnStatus} from '../../api/types';
import {errorMessage} from '../../lib/errors';
import {useAuth} from '../../auth/AuthProvider';
import {checkLink, describeLink, isTorrentLink} from './linkDetect';
import {isNoVpnMode, showsVpnLine, torrentsOff, torrentsWait} from '../../lib/vpn';
import {VpnLine} from './VpnLine';
import {DestinationSelect} from './DestinationSelect';

const styles = stylex.create({
  panel: {
    display: 'flex',
    flexDirection: 'column',
    containerType: 'inline-size',
    // Reserve the full hit area above the dock on short phones.
    '--popcorn-add-gap': {default: '12px', '@media (max-width: 559px) and (max-height: 600px)': '8px'},
    gap: 'var(--popcorn-add-gap)',
    padding: {
      default: 24,
      '@media (max-width: 559px)': 16,
      '@media (max-width: 559px) and (max-height: 600px)': 12,
    },
    borderRadius: 'var(--radius-container)',
    '--popcorn-control-well': 'var(--kozu-surface)',
    backgroundColor: 'var(--kozu-subtle)',
    marginBottom: {
      default: 32,
      '@media (max-width: 559px)': 16,
      '@media (max-width: 559px) and (max-height: 600px)': 12,
    },
  },
  form: {
    display: 'grid',
    // Use the space inside the panel, including on phones in landscape.
    gridTemplateColumns: {
      default: 'minmax(0, 1fr)',
      '@container (width >= 28rem)': 'minmax(0, 3fr) minmax(12.75rem, 2fr) auto',
    },
    alignItems: 'start',
    columnGap: 12,
    rowGap: {default: 16, '@container (width < 28rem)': 'var(--popcorn-add-gap)'},
  },
  field: {
    minWidth: 0,
  },
  destination: {minWidth: 0},
  linkInput: {paddingInlineStart: 'var(--spacing-4)'},
  submit: {
    alignSelf: 'end',
    minWidth: 112,
  },
  feedback: {
    gridColumn: '1 / -1',
    display: 'flex',
    alignItems: 'flex-start',
    gap: 8,
    minHeight: 20,
    margin: 0,
    color: colorVars['--color-text-secondary'],
    fontSize: 'var(--text-supporting-size)',
    lineHeight: 1.5,
    overflowWrap: 'anywhere',
  },
  feedbackError: {
    color: colorVars['--color-error'],
  },
  feedbackIcon: {
    display: 'inline-flex',
    flexShrink: 0,
    marginTop: 2,
  },
  others: {
    display: 'flex',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: 8,
  },
  otherButton: {
    flex: {default: '0 0 auto', '@container (15rem <= width < 21rem)': '1 1 0', '@container (width < 15rem)': '1 1 100%'},
    minWidth: 0,
  },
  sourceAction: {
    paddingInline: {default: 16, '@container (width < 21rem)': 8},
    minHeight: 'var(--popcorn-control-height)',
    height: 'auto',
    paddingBlock: 8,
    whiteSpace: 'normal',
    overflowWrap: 'anywhere',
  },
  dropHint: {
    // Touch screens cannot drop files.
    display: {default: 'inline', '@media (pointer: coarse)': 'none'},
    marginInlineStart: {default: 8, '@media (max-width: 559px)': 0},
    flexBasis: {default: 'auto', '@media (max-width: 559px)': '100%'},
  },
  hiddenInput: {
    display: 'none',
  },
});

const KIND_ICON: Record<'magnet' | 'torrent-url' | 'http', LucideIcon> = {
  magnet: Magnet,
  'torrent-url': FileUp,
  http: Globe,
};

export interface AddPanelProps {
  libraryId: string;
  onLibrary: (value: string) => void;
  isOwner: boolean;
  vpnStatus: VpnStatus | null;
  vpnUnavailable: boolean;
  /** The downloads could not be loaded: the server is not answering. */
  isServerQuiet?: boolean;
  uploadInputRef: RefObject<HTMLInputElement | null>;
  linkInputRef: RefObject<HTMLInputElement | null>;
  isAddingTorrents: boolean;
  onAdded: (download: Download, trigger: HTMLButtonElement | null) => void;
  onPickFiles: (files: File[], trigger: HTMLButtonElement | null) => void;
  onPickTorrents: (files: File[], trigger: HTMLButtonElement | null) => void;
}

export function AddPanel({
  libraryId, onLibrary,
  isOwner,
  vpnStatus,
  vpnUnavailable,
  isServerQuiet = false,
  uploadInputRef,
  linkInputRef,
  isAddingTorrents,
  onAdded,
  onPickFiles,
  onPickTorrents,
}: AddPanelProps) {
  const {downloadSession} = useAuth();
  const [value, setValue] = useState('');
  const [touched, setTouched] = useState(false);
  const [isBusy, setIsBusy] = useState(false);
  const [serverError, setServerError] = useState<string | null>(null);
  const torrentInputId = 'downloads-torrent-input';
  const submitButton = useRef<HTMLButtonElement>(null);
  const uploadButton = useRef<HTMLButtonElement>(null);
  const torrentButton = useRef<HTMLButtonElement>(null);

  const check = checkLink(value);
  const torrentsQueue = torrentsWait(vpnStatus, vpnUnavailable);
  const noVpn = isNoVpnMode(vpnStatus);

  let feedback: {text: string; icon: LucideIcon; isError: boolean};
  if (serverError) {
    feedback = {text: serverError, icon: CircleAlert, isError: true};
  } else if (check.status === 'invalid' && touched) {
    feedback = {text: check.message, icon: CircleAlert, isError: true};
  } else if (check.status === 'ok') {
    const isTorrent = isTorrentLink(check.link);
    const parts = [
      check.extracted ? 'Found a link in the pasted text.' : null,
      isTorrent && torrentsOff(vpnStatus)
        ? 'A torrent. Torrents are off on this server, so it cannot be added.'
        : describeLink(check.link, {viaVpn: !noVpn}),
    ];
    if (isTorrent && torrentsQueue) parts.push('It waits until the VPN is ready.');
    feedback = {text: parts.filter(Boolean).join(' '), icon: KIND_ICON[check.link.kind], isError: false};
  } else {
    // Never promise magnets on a server where torrents are off.
    feedback = {
      text: torrentsOff(vpnStatus)
        ? 'Web links download right away. Magnet links cannot start while torrents are off.'
        : '',
      icon: Link2,
      isError: false,
    };
  }

  const onSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (isBusy) return;
    setTouched(true);
    setServerError(null);
    if (check.status === 'empty') {
      setServerError('Paste a web link or a magnet link first.');
      return;
    }
    const session = downloadSession();
    if (check.status === 'invalid' || !session) return;
    setIsBusy(true);
    try {
      const download = await downloadsApi.create({url: check.link.url, library_id: libraryId || undefined}, session);
      if (session.signal.aborted) return;
      onAdded(download, submitButton.current);
      setValue('');
      setTouched(false);
    } catch (error) {
      if (error instanceof ApiError && error.code === 'vpn_unavailable') {
        setServerError(
          error.message ||
            'Torrents are turned off on this server, so magnet links cannot start. Web links and uploads still work.',
        );
      } else {
        setServerError(errorMessage(error, 'The link was not added. Try again.'));
      }
    } finally {
      setIsBusy(false);
    }
  };

  const onFilesChosen = (event: ChangeEvent<HTMLInputElement>, handler: (files: File[]) => void) => {
    const files = Array.from(event.target.files ?? []);
    // Clear so choosing the same file again (to resume it) fires a change.
    event.target.value = '';
    if (files.length > 0) handler(files);
  };

  const FeedbackIcon = feedback.icon;
  const showError = feedback.isError;

  return (
    <section aria-label="Add to downloads" {...stylex.props(styles.panel)}>
      <form onSubmit={event => void onSubmit(event)} noValidate {...stylex.props(styles.form)}>
        <div {...stylex.props(styles.field)}>
          <TextInput
            ref={linkInputRef}
            label="Link or magnet"
            value={value}
            onChange={next => {
              setValue(next);
              setServerError(null);
              if (!next.trim()) setTouched(false);
            }}
            placeholder="https://…"
            xstyle={styles.linkInput}
            htmlName="link"
            autoComplete="off"
            hasClear
            isDisabled={isBusy}
            status={showError ? {type: 'error'} : undefined}
            width="100%"
          />
        </div>
        <div {...stylex.props(styles.destination)}>
          <DestinationSelect value={libraryId} onChange={onLibrary} disabled={isBusy || isAddingTorrents} />
        </div>
        <div {...stylex.props(styles.submit)}>
          <Button ref={submitButton} type="submit" variant="primary" label={check.status === 'ok' && isTorrentLink(check.link) ? 'Review torrent' : 'Add'} isLoading={isBusy} width="100%" />
        </div>
        {/* Only problems are announced; the description changes on every keystroke. */}
        {feedback.text ? <p
          key={showError ? 'error' : 'hint'}
          role={showError ? 'alert' : undefined}
          {...stylex.props(styles.feedback, showError && styles.feedbackError)}>
          <span {...stylex.props(styles.feedbackIcon)} aria-hidden="true">
            <FeedbackIcon size={15} strokeWidth={2} />
          </span>
          <span>{feedback.text}</span>
        </p> : null}
      </form>

      <div data-download-sources {...stylex.props(styles.others)}>
        <input
          ref={uploadInputRef}
          type="file"
          multiple
          tabIndex={-1}
          aria-hidden="true"
          onChange={event => onFilesChosen(event, files => onPickFiles(files, uploadButton.current))}
          {...stylex.props(styles.hiddenInput)}
        />
        <input
          id={torrentInputId}
          type="file"
          multiple
          accept=".torrent,application/x-bittorrent"
          tabIndex={-1}
          aria-hidden="true"
          onChange={event => onFilesChosen(event, files => onPickTorrents(files, torrentButton.current))}
          {...stylex.props(styles.hiddenInput)}
        />
        <div {...stylex.props(styles.otherButton)}>
          <Button
            ref={uploadButton}
            xstyle={styles.sourceAction}
            label="Upload files"
            variant="secondary"
            icon={<Upload size={16} strokeWidth={1.75} />}
            onClick={() => uploadInputRef.current?.click()}
            width="100%"
          />
        </div>
        <div {...stylex.props(styles.otherButton)}>
          <Button
            ref={torrentButton}
            xstyle={styles.sourceAction}
            label="Add .torrent"
            variant="secondary"
            icon={<FileUp size={16} strokeWidth={1.75} />}
            isLoading={isAddingTorrents}
            onClick={() => (document.getElementById(torrentInputId) as HTMLInputElement | null)?.click()}
            width="100%"
          />
        </div>
        <Text type="supporting" color="secondary" xstyle={styles.dropHint}>
          Or drop files anywhere
        </Text>
      </div>

      {showsVpnLine(vpnStatus, vpnUnavailable, isServerQuiet) ? (
        <div>
          <VpnLine status={vpnStatus} isUnavailable={vpnUnavailable} isOwner={isOwner} />
        </div>
      ) : null}
    </section>
  );
}
