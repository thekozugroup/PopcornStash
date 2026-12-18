/**
 * Settings, System (owner): version and health, disk space, background
 * work, hardware acceleration and streaming (transcode) settings.
 */
import {SuccessMessage} from '../../components/SuccessMessage';
import * as stylex from '@stylexjs/stylex';
import {typographyVars} from '@astryxdesign/core/theme/tokens.stylex';
import {Button} from '@astryxdesign/core/Button';
import {Code} from '@astryxdesign/core/Code';
import {Link} from '@astryxdesign/core/Link';
import {MetadataList, MetadataListItem} from '@astryxdesign/core/MetadataList';
import {NumberInput} from '@astryxdesign/core/NumberInput';
import {ProgressBar} from '@astryxdesign/core/ProgressBar';
import {Selector} from '@astryxdesign/core/Selector';
import {Text} from '@astryxdesign/core/Text';
import {useToast} from '@astryxdesign/core/Toast';
import {useMediaQuery} from '@astryxdesign/core/hooks';
import {useEffect, useRef, useState} from 'react';
import {system} from '../../api/client';
import {useStashEvent} from '../../api/events';
import type {HwAccel, Settings, SystemInfo} from '../../api/types';
import {StatusTag} from '../../components/StatusTag';
import {OwnerOnly} from '../../components/settings/OwnerOnly';
import {LoadError, LoadingRows, RowsPanel} from '../../components/settings/SectionStates';
import {SettingsGroup} from '../../components/settings/SettingsGroup';
import {useResource} from '../../components/settings/useResource';
import {useSettingsDraft} from '../../components/settings/useSettingsDraft';
import {useVpnStatus} from '../../hooks/useVpnStatus';
import {errorMessage} from '../../lib/errors';
import {formatBytes, formatCount} from '../../lib/format';
import {SettingsSectionHeader} from './SettingsSectionHeader';
import {isTorrentsTurnedOff} from './vpn/vpnView';

const styles = stylex.create({
  groups: {
    display: 'flex',
    flexDirection: 'column',
  },
  facts: {
    paddingBlock: 8,
    paddingInline: 20,
  },
  // Counts read as columns (16px between items plus this trailing room), with
  // the same breathing room above and below as a list row.
  jobFacts: {
    paddingBlock: 8,
  },
  jobFact: {
    paddingInlineEnd: 16,
  },
  disk: {
    display: 'flex',
    flexDirection: 'column',
    gap: 10,
    maxWidth: 560,
  },
  note: {
    lineHeight: 1.55,
    maxWidth: '64ch',
  },
  path: {
    fontFamily: typographyVars['--font-family-code'],
    fontSize: '0.875rem',
    overflowWrap: 'anywhere',
  },
  form: {
    display: 'grid',
    gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
    gap: 20,
    maxWidth: 560,
  },
  // Set by STASH_HWACCEL, or warning that the chosen encoder is missing: the field and
  // its sentences take the whole row, so the fields beside it keep their controls level.
  wholeRow: {
    gridColumn: '1 / -1',
  },
  footer: {
    display: 'flex',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: 12,
  },
});

const HWACCEL_NAMES: Record<string, string> = {
  none: 'Off (software)',
  vaapi: 'VAAPI (Intel and AMD)',
  qsv: 'Intel Quick Sync',
  nvenc: 'NVIDIA NVENC',
};

function hwaccelName(value: string): string {
  return HWACCEL_NAMES[value] ?? value.toUpperCase();
}

/** What gives the container the device a hardware encoder needs (docs/deployment.md). */
function hwaccelFix(value: string): string {
  return value === 'nvenc' ? 'Give the container the NVIDIA graphics card.' : 'Add /dev/dri to the container.';
}

const HEIGHTS = [
  {value: '480', label: '480p'},
  {value: '720', label: '720p'},
  {value: '1080', label: '1080p (Full HD)'},
  {value: '1440', label: '1440p'},
  {value: '2160', label: '2160p (4K)'},
];

const QUALITY = [
  {value: '19', label: 'Higher quality', description: 'Sharper, uses more bandwidth'},
  {value: '23', label: 'Balanced', description: 'Recommended for most homes'},
  {value: '28', label: 'Smaller streams', description: 'For slow connections'},
];

/** Reloads system info shortly after background work changes, at most every few seconds. */
function useJobRefresh(reload: () => void) {
  const timer = useRef<number | null>(null);
  useStashEvent('job', () => {
    if (timer.current !== null) return;
    timer.current = window.setTimeout(() => {
      timer.current = null;
      reload();
    }, 3000);
  });
  useEffect(
    () => () => {
      if (timer.current !== null) window.clearTimeout(timer.current);
    },
    [],
  );
}

/**
 * The version without the tool's name, which the row label already shows:
 * "ffmpeg version 6.1.1-3ubuntu5" reads "6.1.1-3ubuntu5".
 */
function ffmpegVersion(raw: string | null): string | null {
  if (!raw) return null;
  return raw.replace(/^ffmpeg\s+version\s+/i, '').trim() || raw;
}

function useFactLabels() {
  const isNarrow = useMediaQuery('(max-width: 639px)');
  return isNarrow ? ({position: 'top'} as const) : ({position: 'start', width: 150} as const);
}

function ServerGroup({info}: {info: SystemInfo}) {
  const labels = useFactLabels();
  // Without the supervisor there is no engine on purpose; say that rather than "not reachable".
  const {status: vpnStatus} = useVpnStatus(!info.torrentd.reachable);
  const isTurnedOff = vpnStatus !== null && isTorrentsTurnedOff(vpnStatus);
  return (
    <SettingsGroup title="This server" description="What is running and whether it is ready.">
      <RowsPanel>
        <div {...stylex.props(styles.facts)}>
          <MetadataList label={labels}>
            <MetadataListItem label="Version">
              {info.version} ·{' '}
              <Link href={info.source} isExternalLink>
                Source code
              </Link>
            </MetadataListItem>
            <MetadataListItem label="Address">
              {info.public_url ?? (
                <Text color="secondary">
                  Not set. Set <Code>STASH_PUBLIC_URL</Code> to the HTTPS address you open PopcornStash at.
                </Text>
              )}
            </MetadataListItem>
            <MetadataListItem label="Passkeys">
              {info.passkeys_ready ? (
                <StatusTag tone="connected">Ready</StatusTag>
              ) : (
                <StatusTag tone="error" wrap>
                  Not ready: needs an HTTPS address in STASH_PUBLIC_URL
                </StatusTag>
              )}
            </MetadataListItem>
            <MetadataListItem label="Torrent engine">
              {info.torrentd.reachable ? (
                <StatusTag tone="connected">Running</StatusTag>
              ) : (
                <StatusTag tone="error" wrap>
                  {isTurnedOff ? 'Off on this server' : 'Not answering. Torrents are unavailable.'}
                </StatusTag>
              )}
            </MetadataListItem>
            <MetadataListItem label="ffmpeg">
              {ffmpegVersion(info.ffmpeg_version) ?? (
                <StatusTag tone="error" wrap>
                  Not found. Videos that need converting will not play.
                </StatusTag>
              )}
            </MetadataListItem>
          </MetadataList>
        </div>
      </RowsPanel>
    </SettingsGroup>
  );
}

function StorageGroup({info}: {info: SystemInfo}) {
  const {total, free} = info.disk;
  const used = Math.max(0, total - free);
  const freeShare = total > 0 ? free / total : 1;
  const isLow = total > 0 && freeShare < 0.1;
  const labels = useFactLabels();
  return (
    <SettingsGroup title="Storage" description="Space on the disk that holds your PopcornStash folder.">
      <div {...stylex.props(styles.disk)}>
        <ProgressBar
          label="Disk space"
          value={used}
          max={total > 0 ? total : 1}
          hasValueLabel
          formatValueLabel={() => `${formatBytes(used)} of ${formatBytes(total)} used`}
          variant={isLow ? 'warning' : 'neutral'}
        />
        <Text as="p" type="supporting" color="secondary" xstyle={styles.note}>
          {isLow
            ? `Only ${formatBytes(free)} free. Downloads stop when the disk is full, so empty the trash or add space.`
            : `${formatBytes(free)} free.`}
        </Text>
      </div>
      <RowsPanel>
        <div {...stylex.props(styles.facts)}>
          <MetadataList label={labels}>
            <MetadataListItem label="Library folder">
              <span {...stylex.props(styles.path)}>{info.stash_root}</span>
            </MetadataListItem>
            <MetadataListItem label="App data">
              <span {...stylex.props(styles.path)}>{info.config_dir}</span>
            </MetadataListItem>
          </MetadataList>
        </div>
      </RowsPanel>
    </SettingsGroup>
  );
}

function JobsGroup({info}: {info: SystemInfo}) {
  const {queued, running, failed} = info.jobs;
  return (
    <SettingsGroup
      title="Background work"
      description="Scanning, sorting, reading video details and making thumbnails. A job that fails is tried up to three times.">
      <RowsPanel>
        <div {...stylex.props(styles.facts)}>
          <MetadataList orientation="horizontal" xstyle={styles.jobFacts}>
            <MetadataListItem label="Waiting" xstyle={styles.jobFact}>{formatCount(queued, 'job')}</MetadataListItem>
            <MetadataListItem label="Running" xstyle={styles.jobFact}>{formatCount(running, 'job')}</MetadataListItem>
            <MetadataListItem label="Failed" xstyle={styles.jobFact}>
              {failed > 0 ? <StatusTag tone="warning">{formatCount(failed, 'job')}</StatusTag> : 'None'}
            </MetadataListItem>
          </MetadataList>
        </div>
      </RowsPanel>
      {failed > 0 ? (
        <Text as="p" type="supporting" color="secondary" xstyle={styles.note}>
          A failed job usually means a file could not be read. The container log names the file.
        </Text>
      ) : null}
    </SettingsGroup>
  );
}

interface TranscodeDraft {
  hwaccel: HwAccel;
  max_height: number;
  crf: number;
  max_sessions: number | null;
}

function pickTranscode(settings: Settings): TranscodeDraft {
  return {...settings.transcode};
}

function PlaybackGroup({info}: {info: SystemInfo | undefined}) {
  const showToast = useToast();
  const form = useSettingsDraft(pickTranscode);
  const [sessionsError, setSessionsError] = useState<string | null>(null);
  const [isSaving, setIsSaving] = useState(false);
  const draft = form.draft;
  const available = new Set(info?.hwaccel.available ?? []);
  const isSetByEnv = info?.hwaccel.set_by_env ?? false;
  // The chosen encoder is not on this server: the server converts on the processor instead.
  const configured = info?.hwaccel.configured ?? 'none';
  const isMissing = info !== undefined && configured !== 'none' && !available.has(configured);

  const found = info
    ? ` Hardware acceleration found on this server: ${
        info.hwaccel.available.length > 0 ? info.hwaccel.available.map(hwaccelName).join(', ') : 'none'
      }.`
    : '';
  const description = `Videos a device cannot play directly are converted while you watch.${found}`;

  if (form.isLoading) {
    return (
      <SettingsGroup title="Streaming" description={description}>
        <LoadingRows rows={2} label="Loading streaming settings" />
      </SettingsGroup>
    );
  }
  if (!draft) {
    return (
      <SettingsGroup title="Streaming" description={description}>
        <LoadError title="Streaming settings did not load" error={form.error} onRetry={form.reload} />
      </SettingsGroup>
    );
  }

  const hwOptions = (['none', 'vaapi', 'qsv', 'nvenc'] as const).map(value => ({
    value,
    label: hwaccelName(value),
    description:
      value === 'none'
        ? 'Works everywhere, uses the most CPU'
        : available.has(value)
          ? 'Found on this server'
          : 'Not found on this server',
    disabled: value !== 'none' && info !== undefined && !available.has(value) && value !== draft.hwaccel,
  }));
  const qualityOptions = QUALITY.some(option => Number(option.value) === draft.crf)
    ? QUALITY
    : [
        ...QUALITY,
        {value: String(draft.crf), label: `Custom (CRF ${draft.crf})`, description: 'Set outside this page'},
      ];
  const heightOptions = HEIGHTS.some(option => Number(option.value) === draft.max_height)
    ? HEIGHTS
    : [...HEIGHTS, {value: String(draft.max_height), label: `${draft.max_height}p`}];

  const save = async () => {
    const sessions = draft.max_sessions;
    if (sessions === null || !Number.isInteger(sessions) || sessions < 1 || sessions > 8) {
      setSessionsError('Enter a whole number from 1 to 8.');
      return;
    }
    setSessionsError(null);
    setIsSaving(true);
    try {
      // While STASH_HWACCEL decides, the server refuses any other value: leave it out.
      const {hwaccel, ...rest} = draft;
      await form.save({transcode: {...rest, ...(isSetByEnv ? {} : {hwaccel}), max_sessions: sessions}});
      showToast({body: <SuccessMessage>Streaming settings saved. New streams use them.</SuccessMessage>});
    } catch (cause) {
      showToast({type: 'error', body: errorMessage(cause, 'The settings were not saved. Try again.')});
    } finally {
      setIsSaving(false);
    }
  };

  return (
    <SettingsGroup title="Streaming" description={description}>
      <div {...stylex.props(styles.form)}>
        <div {...stylex.props((isSetByEnv || isMissing) && styles.wholeRow)}>
          <Selector
            label="Hardware acceleration"
            options={hwOptions}
            value={draft.hwaccel}
            onChange={value => form.edit(current => ({...current, hwaccel: (value ?? 'none') as HwAccel}))}
            isDisabled={isSetByEnv}
            description={
              isSetByEnv
                ? 'To change this, edit or remove STASH_HWACCEL on the container, then recreate it (docker compose up -d, or Apply on Unraid).'
                : undefined
            }
            status={
              isMissing && draft.hwaccel === configured
                ? {
                    type: 'warning',
                    message: `Not found on this server, so videos are converted on the processor. ${hwaccelFix(configured)}`,
                  }
                : undefined
            }
            width="100%"
          />
        </div>
        <Selector
          label="Highest resolution"
          options={heightOptions}
          value={String(draft.max_height)}
          onChange={value => form.edit(current => ({...current, max_height: Number(value ?? current.max_height)}))}
          width="100%"
        />
        <Selector
          label="Quality"
          options={qualityOptions}
          value={String(draft.crf)}
          onChange={value => form.edit(current => ({...current, crf: Number(value ?? current.crf)}))}
          width="100%"
        />
        <NumberInput
          label="Streams at once"
          value={draft.max_sessions}
          onChange={value => {
            form.edit(current => ({...current, max_sessions: value}));
            setSessionsError(null);
          }}
          min={1}
          max={8}
          isIntegerOnly
          status={sessionsError ? {type: 'error', message: sessionsError} : undefined}
          statusVariant="detached"
          width="100%"
        />
      </div>
      <div {...stylex.props(styles.footer)}>
        <Button
          label="Save changes"
          variant={form.isDirty ? 'primary' : 'secondary'}
          onClick={() => void save()}
          isLoading={isSaving}
          isDisabled={!form.isDirty}
        />
        {form.isDirty ? <Button label="Discard" variant="ghost" onClick={form.reset} /> : null}
      </div>
    </SettingsGroup>
  );
}

function SystemSettings() {
  const info = useResource(signal => system.get(signal), {key: 'system'});
  useJobRefresh(info.reload);

  return (
    <>
      <SettingsSectionHeader title="System" subtitle="Storage, version and server health." />
      {info.isLoading ? (
        <div {...stylex.props(styles.groups)}>
          <SettingsGroup title="This server" description="What is running and whether it is ready.">
            <LoadingRows rows={4} label="Loading system information" />
          </SettingsGroup>
        </div>
      ) : info.data ? (
        <div {...stylex.props(styles.groups)}>
          <ServerGroup info={info.data} />
          <StorageGroup info={info.data} />
          <JobsGroup info={info.data} />
          <PlaybackGroup info={info.data} />
        </div>
      ) : (
        <div {...stylex.props(styles.groups)}>
          <SettingsGroup title="This server" description="What is running and whether it is ready.">
            <LoadError title="System information did not load" error={info.error} onRetry={info.reload} />
          </SettingsGroup>
          <PlaybackGroup info={undefined} />
        </div>
      )}
    </>
  );
}

export default function SystemSettingsPage() {
  return (
    <OwnerOnly>
      <SystemSettings />
    </OwnerOnly>
  );
}
