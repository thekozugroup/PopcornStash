/**
 * An in-progress torrent or web download from the server, live through
 * `download` events.
 */
import {Button} from '@astryxdesign/core/Button';
import {IconButton} from '@astryxdesign/core/IconButton';
import {Badge} from '@astryxdesign/core/Badge';
import {MoreMenu} from '@astryxdesign/core/MoreMenu';
import {ArrowDown, ArrowUp, Globe, Magnet, Pause, Play, Upload, Users, type LucideIcon} from 'lucide-react';
import {useRef, useState} from 'react';
import {downloads as downloadsApi} from '../../api/client';
import type {Download, DownloadKind} from '../../api/types';
import {PUBLICATION_NOTE} from '../../api/upload';
import {formatBytes, formatBytesOf, formatCount, formatEta} from '../../lib/format';
import {activeStateWords, canPause, canResume, downloadActionError, fetchingTorrentDetails, transferReadings} from './downloadText';
import {TransferRow} from './TransferRow';

export const KIND_ICON: Record<DownloadKind, LucideIcon> = {
  torrent: Magnet,
  http: Globe,
  upload: Upload,
};

export interface DownloadRowProps {
  download: Download;
  onFiles: (download: Download, trigger: HTMLButtonElement) => void;
  onChanged: (download: Download) => void;
  onRemove: (download: Download, trigger: HTMLButtonElement | null) => void;
  onError: (message: string) => void;
}

export function DownloadRow({download, onFiles, onChanged, onRemove, onError}: DownloadRowProps) {
  const [isBusy, setIsBusy] = useState(false);
  const menu = useRef<HTMLButtonElement>(null);
  const review = download.error === 'Ready to choose files.';
  const pausable = canPause(download);
  const resumable = canResume(download);

  const toggle = async () => {
    setIsBusy(true);
    try {
      const next = resumable ? await downloadsApi.resume(download.id) : await downloadsApi.pause(download.id);
      onChanged(next);
    } catch (error) {
      onError(downloadActionError(resumable ? 'resume' : 'pause', error));
    } finally {
      setIsBusy(false);
    }
  };

  const known = download.total_bytes !== null && download.total_bytes > 0;
  const {progress, showTelemetry} = transferReadings(download);
  const publishing = download.kind === 'upload' && download.state === 'queued';
  const moving = download.state === 'downloading';
  const fetchingDetails = fetchingTorrentDetails(download);
  const waiting = download.kind === 'torrent' && moving && !fetchingDetails &&
    download.error !== 'Checking downloaded files.' && download.peers === 0 && download.down_bps === 0;
  const detail = [
    fetchingDetails ? 'Waiting for a peer to share the file list. Retrying automatically.' : null,
    known ? formatBytesOf(download.done_bytes, download.total_bytes) : download.done_bytes > 0 ? formatBytesOf(download.done_bytes, null) : null,
    moving ? formatEta(download.eta_s) : null,
  ].filter(Boolean).join(' · ');
  const down = `${formatBytes(download.down_bps)}/s`;
  const up = `${formatBytes(download.up_bps)}/s`;
  const peers = download.peers === null ? 'Peers pending' : formatCount(download.peers, 'peer');

  return (
    <TransferRow
      icon={KIND_ICON[download.kind]}
      name={download.name}
      stateText={activeStateWords(download)}
      progress={progress}
      tone={download.state === 'paused' || download.state === 'queued' ? 'paused' : 'active'}
      detail={detail}
      note={publishing ? download.error || PUBLICATION_NOTE : waiting ? 'PopcornStash will keep looking for peers.' : undefined}
      telemetry={showTelemetry &&
        <>
          <span role="img" aria-label={`Download speed: ${down}`}><Badge variant="neutral" icon={<ArrowDown size={12} />} label={down} /></span>
          {download.kind === 'torrent' ? <>
            <span role="img" aria-label={`Upload speed: ${up}`}><Badge variant="neutral" icon={<ArrowUp size={12} />} label={up} /></span>
            <span role="img" aria-label={download.peers === null ? 'Connected peers: not reported yet' : `${peers} connected`}><Badge variant="neutral" icon={<Users size={12} />} label={peers} /></span>
          </> : null}
        </>
      }
      actions={!publishing &&
        <>
          {download.kind === 'torrent' && <Button label={review ? 'Review files' : 'Files'} variant="ghost"
            aria-label={`${review ? 'Review files for' : 'Files for'} ${download.name}`} onClick={event => onFiles(download, event.currentTarget)} />}
          {!review && (pausable || resumable) ? (
            <IconButton
              label={resumable ? `Resume ${download.name}` : `Pause ${download.name}`}
              tooltip={resumable ? 'Resume' : 'Pause'}
              icon={resumable ? <Play size={16} strokeWidth={1.75} /> : <Pause size={16} strokeWidth={1.75} />}
              variant="ghost"
              isLoading={isBusy}
              onClick={() => void toggle()}
            />
          ) : null}
          <MoreMenu
            ref={menu}
            label={`More for ${download.name}`}
            alignment="end"
            items={[{label: 'Remove…', variant: 'destructive', onClick: () => onRemove(download, menu.current)}]}
          />
        </>
      }
    />
  );
}
