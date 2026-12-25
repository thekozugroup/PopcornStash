import * as stylex from '@stylexjs/stylex';
import {AlertDialog} from '@astryxdesign/core/AlertDialog';
import {Button} from '@astryxdesign/core/Button';
import {Heading} from '@astryxdesign/core/Heading';
import {ProgressBar} from '@astryxdesign/core/ProgressBar';
import {Switch} from '@astryxdesign/core/Switch';
import {Text} from '@astryxdesign/core/Text';
import {useState} from 'react';
import type {ConversionPolicy, ConversionSavings, ConversionView, TranscodingOverview} from '../../api/types';
import {formatBytes} from '../../lib/format';
import {confirmation, type ConversionScope, percent, sameScope, storageSummary} from './useLiveTranscoding';

const styles = stylex.create({
  group: {display: 'flex', flexDirection: 'column', gap: 8, minWidth: 0, overflowWrap: 'anywhere'},
  facts: {display: 'flex', alignItems: 'baseline', justifyContent: 'space-between', flexWrap: 'wrap', columnGap: 16, rowGap: 4},
  action: {alignSelf: 'flex-start', minHeight: 'var(--kozu-touch-target)', height: 'auto', whiteSpace: 'normal'},
  dialog: {overflowWrap: 'anywhere'},
  toggle: {
    display: 'flex', alignItems: 'center', position: 'relative', minHeight: 'var(--kozu-touch-target)',
    paddingInlineEnd: 4, minWidth: 0, overflowWrap: 'anywhere',
  },
});

export function StorageSavings({savings}: {savings: ConversionSavings}) {
  const summary = storageSummary(savings);
  return <div {...stylex.props(styles.group)}>
    <div {...stylex.props(styles.facts)}>
      <Text hasTabularNumbers>{summary.usage}</Text>
      <Text hasTabularNumbers weight="semibold">{summary.savings}</Text>
    </div>
    {savings.original_bytes > 0 ? (
      <ProgressBar label="Current storage compared with original size" isLabelHidden variant="accent"
        value={summary.current} formatValueLabel={() => `${summary.usage}. ${summary.savings}.`} />
    ) : null}
  </div>;
}

// Astryx scopes xstyle to the field wrapper. Extend the actual input and its
// associated label within this row, keeping the track and focus ring compact.
export function ConversionSwitch({label, value, onChange, isDisabled}: {
  label: string; value: boolean; onChange: (enabled: boolean) => void; isDisabled: boolean;
}) {
  return <div data-conversion-switch="" {...stylex.props(styles.toggle)}>
    <style href="conversion-switch-target" precedence="default">{`
      [data-conversion-switch] input[role="switch"] {
        min-inline-size: var(--kozu-touch-target);
        min-block-size: var(--kozu-touch-target);
      }
      [data-conversion-switch] label {
        color: var(--kozu-ink);
        font-size: 1rem;
        font-weight: 600;
        line-height: 1.4;
        unicode-bidi: plaintext;
      }
      [data-conversion-switch] label::after {
        content: "";
        position: absolute;
        inset: 0;
      }
    `}</style>
    <Switch label={label} value={value} onChange={onChange} labelPosition="start" labelSpacing="spread"
      width="100%" isDisabled={isDisabled} />
  </div>;
}

type Review = {scope: ConversionScope; draft: ConversionPolicy; run: () => Promise<void>};

// Dismiss a pending decision if a refresh changes its scope or loses access.
export function useConversionConfirm(scopes: ConversionScope[], stale: boolean, busy: boolean) {
  const [review, setReview] = useState<Review & {submitting?: boolean}>();
  const [dismissal, setDismissal] = useState<{id: string; message: string}>();
  const clearDismissal = () => setDismissal(undefined);
  function ask(next: Review) {
    clearDismissal();
    setReview(next);
  }
  const current = review && scopes.find(scope => scope.id === review.scope.id);
  if (review && !review.submitting && !busy && (stale || !current || !sameScope(current, review.scope))) {
    const reason = !current ? 'This library is no longer available. Refresh the library list.'
      : stale ? 'Updates paused. Refresh and review the settings again.'
      : current.name !== review.scope.name ? 'The library was renamed. Check the new name and review your changes.'
      : 'Conversion settings changed. Review the latest settings and try again.';
    setDismissal({id: review.scope.id, message: `Confirmation closed. ${reason}`});
    setReview(undefined);
  }
  // Keep the dialog mounted through close so Astryx can return focus.
  const dialog = <AlertDialog
    {...(review ? confirmation(review.scope.name, review.draft) : {title: '', description: '', actionLabel: ''})}
    xstyle={styles.dialog}
    isOpen={Boolean(review)}
    onOpenChange={open => { if (!open && !busy) setReview(undefined); }}
    isActionLoading={busy}
    onAction={async () => {
      if (!review || review.submitting || busy || stale) return;
      // The response itself can update the scope before the dialog closes.
      setReview({...review, submitting: true});
      try { await review.run(); } finally { setReview(undefined); }
    }}
  />;
  return {ask, dialog, dismissal, clearDismissal};
}

const states: Record<string, string> = {
  encoding: 'Converting', verifying: 'Checking video', publishing: 'Replacing original',
  complete: 'Complete', skipped: 'Original kept', failed: 'Needs attention', cancelled: 'Stopped',
};

export function ConversionJob({job}: {job: ConversionView['jobs'][number] | TranscodingOverview['jobs'][number]}) {
  const state = states[job.state] ?? job.state;
  const library = 'library_name' in job ? job.library_name : null;
  return <div {...stylex.props(styles.group)}>
    <Heading level={4}>{job.title}</Heading>
    {library || job.encoder ? <Text type="supporting" color="secondary">{[library, job.encoder].filter(Boolean).join(' · ')}</Text> : null}
    {job.state === 'encoding' || job.state === 'verifying' ? (
      <ProgressBar label={state} value={Math.round(job.progress * 100)} hasValueLabel />
    ) : job.state === 'publishing' ? <ProgressBar label={state} isIndeterminate /> : <Text weight="medium">{state}</Text>}
    <Text type="supporting" color="secondary">
      {job.result_bytes != null
        ? `${formatBytes(job.original_bytes)} to ${formatBytes(job.result_bytes)} · ${formatBytes(job.saved_bytes)} saved (${percent(job.original_bytes > 0 ? job.saved_bytes * 100 / job.original_bytes : 0)})`
        : `Original size ${formatBytes(job.original_bytes)}`}
    </Text>
    {job.message ? <Text type="supporting" color="secondary">{job.message}</Text> : null}
    {'library_id' in job && (job.state === 'failed' || job.state === 'cancelled') ? (
      <Button label={`Review options for ${job.library_name}`} variant="ghost" xstyle={styles.action}
        href={`/settings/transcoding/${encodeURIComponent(job.library_id)}`}>Review options</Button>
    ) : null}
  </div>;
}
