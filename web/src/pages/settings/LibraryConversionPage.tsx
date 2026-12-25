import * as stylex from '@stylexjs/stylex';
import {Button} from '@astryxdesign/core/Button';
import {Banner} from '@astryxdesign/core/Banner';
import {Heading} from '@astryxdesign/core/Heading';
import {Selector} from '@astryxdesign/core/Selector';
import {Text} from '@astryxdesign/core/Text';
import {ChevronLeft} from 'lucide-react';
import {useState, type FormEvent} from 'react';
import {useParams} from 'react-router';
import {libraries} from '../../api/client';
import type {ConversionPolicy, ConversionView} from '../../api/types';
import {OwnerOnly} from '../../components/settings/OwnerOnly';
import {SettingsGroup} from '../../components/settings/SettingsGroup';
import {useDocumentTitle} from '../../components/PageHeader';
import {ConversionJob, ConversionSwitch, StorageSavings, useConversionConfirm} from './ConversionSavings';
import {canClear, canRetry, checkLibrary, type ConversionScope, isActive, samePolicy, useConversionResult, useLiveConversion, writeConversion} from './useLiveTranscoding';

const styles = stylex.create({
  page: {minWidth: 0, overflowWrap: 'anywhere'},
  action: {minHeight: 'var(--kozu-touch-target)', height: 'auto', whiteSpace: 'normal'},
  back: {marginInlineStart: -12, marginBottom: 8},
  heading: {marginBottom: 24},
  field: {display: 'flex', flexDirection: 'column', gap: 16, maxWidth: 520, minWidth: 0},
  row: {display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 8},
});

export default function Component() {
  const {id = ''} = useParams();
  return <OwnerOnly><ConversionSettings key={id} id={id} /></OwnerOnly>;
}

function ConversionSettings({id}: {id: string}) {
  const live = useLiveConversion(id);
  const review = useConversionConfirm(live.data ? [{...live.data, id}] : [], live.stale, live.busy);
  useDocumentTitle('Video conversion');
  return <div {...stylex.props(styles.page)}>
    <Button label="Transcoding" variant="ghost" icon={<ChevronLeft size={18} aria-hidden="true" />}
      href="/settings/transcoding" xstyle={[styles.action, styles.back]} />
    {live.stale && (live.error || live.data) ? (
      <Banner status="warning" title="Could not refresh conversion settings" xstyle={styles.heading}
        description="Changes are paused until this page reconnects.">
        <Button label="Refresh" onClick={live.reload} xstyle={styles.action} />
      </Banner>
    ) : null}
    {review.dialog}
    {!live.data && review.dismissal ? <Text role="alert">{review.dismissal.message}</Text> : null}
    {live.data ? <Options id={id} live={live} view={live.data} review={review} /> : !live.error ? <Text role="status">Loading conversion settings…</Text> : null}
  </div>;
}

type OptionsProps = {
  id: string; live: ReturnType<typeof useLiveConversion>; view: ConversionView & {name: string}; review: ReturnType<typeof useConversionConfirm>;
};
type Edit = {base: ConversionPolicy; name: string; token?: string; draft: ConversionPolicy};
type Action = 'save' | 'retry' | 'clear';

function Options({id, live, view, review}: OptionsProps) {
  const scope = {id, name: view.name, policy: view.policy, policy_token: view.policy_token};
  const {ask, dismissal, clearDismissal} = review;
  const [edit, setEdit] = useState<Edit>();
  const [result, setResult] = useConversionResult<{action: Action}>([scope], live.stale);
  const [pending, setPending] = useState<Action>();
  const draft = edit?.draft ?? view.policy;
  const conflict = edit && (edit.name !== view.name || edit.token !== view.policy_token || !samePolicy(edit.base, view.policy));
  const disabled = live.busy || live.stale;
  const active = view.jobs.filter(isActive);
  const recent = view.jobs.filter(job => !isActive(job));
  const retryable = view.retryable ?? recent.filter(job => job.state === 'failed' || job.state === 'cancelled').length;
  const retryAllowed = !conflict && canRetry(view.policy, draft, disabled);
  const matching = view.encoders.find(e => e.codec === draft.codec && (draft.compute === 'auto' || e.hardware === (draft.compute === 'hardware')));

  function change(patch: Partial<ConversionPolicy>) {
    clearDismissal();
    const next = {...draft, ...patch};
    setEdit(samePolicy(next, view.policy) ? undefined : {base: edit?.base ?? view.policy, name: edit?.name ?? view.name, token: edit ? edit.token : view.policy_token, draft: next});
    setResult(undefined);
  }

  async function run(action: Action) {
    if (disabled || (action === 'save' && conflict) || (action === 'retry' && !retryAllowed) || (action === 'clear' && !canClear(recent, disabled))) return;
    setPending(action);
    clearDismissal();
    setResult(undefined);
    let saved: ConversionScope | undefined;
    const ok = await live.mutate(async () => {
      if (action === 'clear') {
        const next = await libraries.clearConversionActivity(id);
        return {...next, name: next.library_name ?? view.name};
      }
      const next = await writeConversion(scope, action === 'save' ? draft : 'retry');
      saved = {id, name: next.name, policy: next.policy, policy_token: next.policy_token};
      return next;
    }, action === 'clear' ? undefined : () => checkLibrary(id, view));
    if (ok && action === 'save') setEdit(undefined);
    const success = {
      save: draft.enabled ? 'Saved. Automatic conversion is on.' : 'Saved. Automatic conversion is off.',
      retry: 'Failed and stopped videos will be checked again.',
      clear: 'Finished activity cleared. Savings are unchanged.',
    };
    setResult({action, saved, message: ok ? success[action] : 'Could not confirm the change. Check the latest settings and try again.'});
    setPending(undefined);
  }

  function save(event: FormEvent) {
    event.preventDefault();
    if (!edit || disabled || conflict) return;
    if (draft.enabled || view.policy.enabled) {
      ask({scope, draft, run: () => run('save')});
    } else {
      void run('save');
    }
  }

  return <>
    <Heading level={2} xstyle={styles.heading}>Video conversion for <bdi>{view.name}</bdi></Heading>
    {active.length > 0 ? <SettingsGroup title="In progress">
      {active.map(job => <ConversionJob key={job.id} job={job} />)}
    </SettingsGroup> : null}
    <form onSubmit={save}>
      <SettingsGroup title="Options" description="Only smaller, verified MKV files replace originals. Favourites and watch progress stay.">
        <div {...stylex.props(styles.field)}>
          <ConversionSwitch label="Convert automatically" value={draft.enabled} onChange={enabled => change({enabled})} isDisabled={disabled} />
          <Text type="supporting" color="secondary">{draft.enabled
            ? 'Applies to existing videos and new imports. Downloads finish before conversion starts.'
            : view.policy.enabled ? 'Turning this off stops active conversions. Completed replacements stay.'
            : 'Turn on to check existing videos and new imports.'}</Text>
          <Selector label="Video format" value={draft.codec} onChange={codec => change({codec: codec as ConversionPolicy['codec']})}
            options={[{value: 'av1', label: 'AV1'}, {value: 'hevc', label: 'H.265 (HEVC)'}]}
            description="Matching video tracks can be copied without re-encoding." presentation="adaptive" width="100%" isDisabled={disabled} />
          <Selector label="Quality" value={draft.quality} onChange={quality => change({quality: quality as ConversionPolicy['quality']})}
            options={[{value: 'high', label: 'Higher quality'}, {value: 'balanced', label: 'Balanced'}, {value: 'small', label: 'Smaller files'}]}
            description="Higher quality keeps more detail when converting." presentation="adaptive" width="100%" isDisabled={disabled} />
          <Selector label="Processing" value={draft.compute} onChange={compute => change({compute: compute as ConversionPolicy['compute']})}
            options={[{value: 'auto', label: 'Automatic'}, {value: 'hardware', label: 'GPU only'}, {value: 'cpu', label: 'CPU only'}]}
            description="Automatic uses a compatible GPU first, then the CPU." presentation="adaptive" width="100%" isDisabled={disabled} />
          <Text type="supporting" color="secondary">{matching ? `Available on this server: ${matching.label}` : 'No working encoder for this choice. Originals will be kept.'}</Text>
          {dismissal || (conflict && pending !== 'save') ? <Text role="alert">
            {dismissal?.message ?? 'Library settings changed elsewhere.'}
            {conflict ? ' Discard your edits to load the latest settings.' : ''}
          </Text> : null}
          <div {...stylex.props(styles.row)}>
            <Button type="submit" variant="primary" label="Save changes" xstyle={styles.action}
              tooltip={!edit && !disabled ? 'No unsaved changes' : undefined}
              isLoading={pending === 'save'} isDisabled={disabled || !edit || conflict} />
            {edit ? <Button type="button" variant="ghost" label="Discard changes" xstyle={styles.action} isDisabled={live.busy}
              onClick={() => { clearDismissal(); setEdit(undefined); setResult(undefined); }} /> : null}
          </div>
          {result?.action === 'save' ? <Text role="status">{result.message}</Text> : null}
        </div>
      </SettingsGroup>
    </form>
    <SettingsGroup title="Storage savings" description="Verified savings for videos still in this library.">
      <StorageSavings savings={view.savings} />
    </SettingsGroup>
    <SettingsGroup title="Recent activity" description={view.policy.enabled
      ? `${view.pending} ${view.pending === 1 ? 'video' : 'videos'} waiting to be checked.` : 'Automatic conversion is off.'}>
      {retryable > 0 ? <div {...stylex.props(styles.field)}>
        <div {...stylex.props(styles.row)}>
          <Button label="Retry stopped conversions" xstyle={styles.action} onClick={() => void run('retry')}
            isLoading={pending === 'retry'} isDisabled={!retryAllowed} />
        </div>
        <Text type="supporting" color="secondary">{live.stale ? 'Refresh to retry.' : edit ? 'Save or discard changes before retrying.'
          : !view.policy.enabled ? 'Turn on automatic conversion to retry.' : `Includes failed and stopped conversions, even after clearing activity (${retryable}).`}</Text>
      </div> : null}
      {result?.action === 'retry' ? <Text role="status">{result.message}</Text> : null}
      <div {...stylex.props(styles.row)}>
        <Button xstyle={styles.action} label="Clear finished activity" variant="ghost" onClick={() => void run('clear')}
          isLoading={pending === 'clear'} isDisabled={!canClear(recent, disabled)} />
        <Text type="supporting" color="secondary">Active conversions and savings stay.</Text>
      </div>
      {result?.action === 'clear' ? <Text role="status">{result.message}</Text> : null}
      {recent.length === 0 ? <Text color="secondary">No finished conversions to show.</Text> : recent.map(job => <ConversionJob key={job.id} job={job} />)}
    </SettingsGroup>
  </>;
}
