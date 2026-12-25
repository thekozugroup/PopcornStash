import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {Banner} from '@astryxdesign/core/Banner';
import {Button} from '@astryxdesign/core/Button';
import {Text} from '@astryxdesign/core/Text';
import {useState} from 'react';
import {libraries} from '../../api/client';
import type {TranscodingOverview} from '../../api/types';
import {OwnerOnly} from '../../components/settings/OwnerOnly';
import {SettingsGroup} from '../../components/settings/SettingsGroup';
import {SettingsSectionHeader} from './SettingsSectionHeader';
import {canClear, checkLibrary, type ConversionScope, isActive, useConversionResult, useLiveTranscoding, writeConversion} from './useLiveTranscoding';
import {ConversionJob, ConversionSwitch, StorageSavings, useConversionConfirm} from './ConversionSavings';

const styles = stylex.create({
  list: {display: 'flex', flexDirection: 'column', gap: 12, minWidth: 0},
  row: {
    display: 'flex', flexDirection: 'column', gap: 12, minWidth: 0,
    padding: {default: 20, '@media (max-width: 520px)': 16},
    backgroundColor: colorVars['--color-background-muted'],
    borderRadius: 'var(--kozu-radius-panel)',
    '--popcorn-control-well': 'var(--kozu-surface)',
  },
  banner: {marginBottom: 24},
  action: {minHeight: 'var(--kozu-touch-target)', height: 'auto', whiteSpace: 'normal'},
  actions: {display: 'flex', alignItems: 'center', flexWrap: 'wrap', gap: 8, justifyContent: 'space-between'},
  updates: {marginTop: -16, marginBottom: 20, display: 'flex', flexWrap: 'wrap', alignItems: 'center', columnGap: 8, rowGap: 4},
  time: {minWidth: 0, overflowWrap: 'anywhere'},
  clock: {whiteSpace: 'nowrap'},
  refresh: {flexShrink: 0},
});

export default function Component() { return <OwnerOnly><TranscodingSettings /></OwnerOnly>; }

function TranscodingSettings() {
  const live = useLiveTranscoding();
  const review = useConversionConfirm(live.data?.libraries ?? [], live.stale, live.busy);
  const paused = live.error || (live.updated > 0 && live.stale);
  return <>
    <SettingsSectionHeader title="Transcoding" subtitle="Only smaller, verified MKV files replace originals." />
    <div {...stylex.props(styles.updates)}>
      <Text type="supporting" color="secondary" xstyle={styles.time} hasTabularNumbers>
        {paused ? live.updated ? 'Last updated' : 'Updates paused' : live.updated ? 'Updated' : 'Connecting…'}
        {live.updated ? <> <time dateTime={new Date(live.updated).toISOString()} {...stylex.props(styles.clock)}>{new Date(live.updated).toLocaleTimeString()}</time></> : null}
      </Text>
      <Button label="Refresh" variant="ghost" xstyle={[styles.action, styles.refresh]} onClick={live.reload} />
    </div>
    {paused ? <Banner xstyle={styles.banner} status="warning" title="Could not refresh activity"
      description="Changes are paused until this page reconnects. Refresh to try again." /> : null}
    {review.dialog}
    {!live.data && review.dismissal ? <Text role="alert">{review.dismissal.message}</Text> : null}
    {live.data ? <Dashboard data={live.data} live={live} review={review} /> : !paused ? <Text role="status">Loading transcoding…</Text> : null}
  </>;
}

function Dashboard({data, live, review}: {
  data: TranscodingOverview; live: ReturnType<typeof useLiveTranscoding>; review: ReturnType<typeof useConversionConfirm>;
}) {
  const {ask, dismissal, clearDismissal} = review;
  const [result, setResult] = useConversionResult<{id?: string}>(data.libraries, live.stale);
  const [clearing, setClearing] = useState(false);
  const active = data.jobs.filter(isActive);
  const recent = data.jobs.filter(job => !isActive(job));
  const disabled = live.busy || live.stale;

  async function clearActivity() {
    if (!canClear(recent, disabled)) return;
    setClearing(true);
    clearDismissal();
    setResult(undefined);
    const ok = await live.mutate(libraries.clearTranscodingActivity);
    setResult({message: ok ? 'Finished activity cleared. Savings are unchanged.' : 'Could not confirm clearing. Refresh to check activity.'});
    setClearing(false);
  }

  function toggle(library: TranscodingOverview['libraries'][number], enabled: boolean) {
    if (disabled) return;
    const policy = {...library.policy, enabled};
    setResult(undefined);
    ask({
      scope: library, draft: policy,
      run: async () => {
        let saved: ConversionScope | undefined;
        const ok = await live.mutate(async () => {
          const next = await writeConversion(library, policy);
          saved = {id: library.id, name: next.name, policy: next.policy, policy_token: next.policy_token};
          return current => ({
            ...current,
            libraries: current.libraries.map(row => row.id === library.id ? {...row, policy: next.policy, policy_token: next.policy_token} : row),
          });
        }, () => checkLibrary(library.id, library));
        setResult({id: library.id, saved, message: ok ? 'Saved.' : 'Could not confirm the change. Check the latest settings and try again.'});
      },
    });
  }

  return <>
    {active.length > 0 ? <SettingsGroup title="In progress">
      {active.map(job => <div key={job.id} {...stylex.props(styles.row)}><ConversionJob job={job} /></div>)}
    </SettingsGroup> : null}
    <SettingsGroup title="Storage savings" description="Current videos across all libraries, including unchanged files.">
      <div {...stylex.props(styles.row)}><StorageSavings savings={data.savings} /></div>
    </SettingsGroup>
    <SettingsGroup title="Libraries" description="Choose which libraries to convert automatically. Review each change before it takes effect.">
      <div {...stylex.props(styles.list)}>
        {dismissal && !data.libraries.some(row => row.id === dismissal.id) ? <Text role="alert">{dismissal.message}</Text> : null}
        {data.libraries.length === 0 ? <Text>No video libraries yet. Create one in Libraries to begin.</Text> : data.libraries.map(library => (
          <div key={library.id} {...stylex.props(styles.row)}>
            <ConversionSwitch label={library.name} value={library.policy.enabled} onChange={enabled => toggle(library, enabled)} isDisabled={disabled} />
            {dismissal?.id === library.id ? <Text role="alert">{dismissal.message}</Text> : null}
            {result?.id === library.id ? <Text role="status">{result.message}</Text> : null}
            <StorageSavings savings={library.savings} />
            <div {...stylex.props(styles.actions)}>
              <Text type="supporting" color="secondary">
                {library.policy.enabled ? 'On' : 'Off'} · {library.policy.codec === 'av1' ? 'AV1' : 'H.265'}
                {library.policy.enabled && library.pending > 0 ? ` · ${library.pending} waiting` : ''}
              </Text>
              <Button xstyle={styles.action} label={`Options for ${library.name}`} variant="secondary"
                href={`/settings/transcoding/${encodeURIComponent(library.id)}`}>Options</Button>
            </div>
          </div>
        ))}
      </div>
    </SettingsGroup>
    <SettingsGroup title="Recent activity" description="Clearing hides finished entries across all libraries. Active conversions and savings stay."
      actions={<>
        <Button xstyle={styles.action} label="Clear finished activity" variant="ghost" onClick={() => void clearActivity()}
          isLoading={clearing} isDisabled={!canClear(recent, disabled)} />
        {result && !result.id ? <Text role="status">{result.message}</Text> : null}
      </>}>
      {recent.length === 0 ? <Text color="secondary">No finished conversions.</Text> : recent.map(job => (
        <div key={job.id} {...stylex.props(styles.row)}><ConversionJob job={job} /></div>
      ))}
    </SettingsGroup>
  </>;
}
