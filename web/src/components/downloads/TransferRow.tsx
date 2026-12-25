/**
 * One row of the In progress list: torrents, web downloads and browser
 * uploads share it. Title, status, telemetry and progress stay grouped.
 */
import * as stylex from '@stylexjs/stylex';
import {colorVars} from '@astryxdesign/core/theme/tokens.stylex';
import {ProgressBar} from '@astryxdesign/core/ProgressBar';
import {Text} from '@astryxdesign/core/Text';
import {Badge} from '@astryxdesign/core/Badge';
import type {LucideIcon} from 'lucide-react';
import type {ReactNode} from 'react';
import {formatPercent} from '../../lib/format';
import './TransferRow.css';

export const rowStyles = stylex.create({
  list: {
    margin: 0,
    padding: 0,
    listStyle: 'none',
  },
});

const styles = stylex.create({
  row: {
    display: 'grid',
    gridTemplateColumns: 'auto minmax(0, 1fr) auto',
    columnGap: {default: 16, '@media (max-width: 559px)': 12},
    rowGap: 6,
    alignItems: 'center',
    paddingBlock: {default: 20, '@media (max-width: 559px)': 12},
    paddingInline: {default: 20, '@media (max-width: 559px)': 16},
  },
  icon: {
    gridRow: {default: 'auto', '@container (17rem <= width < 32rem)': '1 / 3', '@container (width < 17rem)': '1'},
    alignSelf: {default: 'center', '@container (width < 17rem)': 'start'},
    display: 'grid',
    placeItems: 'center',
    width: {default: 64, '@media (max-width: 559px)': 40},
    height: {default: 64, '@media (max-width: 559px)': 40},
    borderRadius: 'var(--popcorn-radius-glyph)',
    backgroundColor: colorVars['--color-background-surface'],
    color: colorVars['--color-icon-secondary'],
  },
  title: {
    fontSize: 'var(--popcorn-item-size)',
    lineHeight: 1.4,
    letterSpacing: '-0.01em',
    minWidth: 0,
    overflow: 'hidden',
  },
  body: {
    display: {default: 'flex', '@container (width < 32rem)': 'contents'},
    flexDirection: 'column',
    gap: 10,
    minWidth: 0,
  },
  stateLine: {
    gridColumn: {default: 'auto', '@container (17rem <= width < 32rem)': '2 / 4', '@container (width < 17rem)': '1 / -1'},
    gridRow: {default: 'auto', '@container (width < 32rem)': '2'},
    display: 'flex',
    alignItems: 'center',
    flexWrap: 'wrap',
    columnGap: 12,
    rowGap: 4,
    minWidth: 0,
  },
  stateText: {
    minWidth: 0,
    overflowWrap: 'anywhere',
  },
  percent: {
    flexShrink: 0,
    fontVariantNumeric: 'tabular-nums',
  },
  titleLine: {
    gridColumn: {default: 'auto', '@container (width < 32rem)': '2 / -1'},
    gridRow: {default: 'auto', '@container (width < 32rem)': '1'},
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: 10,
    minWidth: 0,
  },
  telemetry: {
    display: 'flex',
    minWidth: 0,
    alignItems: 'center',
    gap: 4,
    flexWrap: 'wrap',
    '--color-background-gray': 'var(--kozu-surface)',
    fontVariantNumeric: 'tabular-nums',
  },
  meta: {
    display: 'flex',
    flexWrap: 'wrap',
    columnGap: 12,
    rowGap: 2,
    margin: 0,
    padding: 0,
    listStyle: 'none',
    color: colorVars['--color-text-secondary'],
    fontSize: 'var(--text-supporting-size)',
    lineHeight: 1.5,
    fontVariantNumeric: 'tabular-nums',
  },
  actions: {
    gridColumn: {default: 'auto', '@container (width < 32rem)': '1 / -1'},
    gridRow: {default: 'auto', '@container (width < 32rem)': '5'},
    display: 'flex',
    flexWrap: 'wrap',
    justifyContent: 'flex-end',
    alignItems: 'center',
    gap: 8,
  },
  error: {
    color: colorVars['--color-error'],
  },
  progress: {
    gridColumn: {default: 'auto', '@container (17rem <= width < 32rem)': '2 / 4', '@container (width < 17rem)': '1 / -1'},
    gridRow: {default: 'auto', '@container (width < 32rem)': '3'},
  },
  note: {
    gridColumn: {default: 'auto', '@container (17rem <= width < 32rem)': '2 / 4', '@container (width < 17rem)': '1 / -1'},
    gridRow: {default: 'auto', '@container (width < 32rem)': '4'},
    overflowWrap: 'anywhere',
  },
});

export type TransferTone = 'active' | 'paused' | 'failed';

export interface TransferRowProps {
  icon: LucideIcon;
  name: string;
  /** One changing status, for example "Downloading". */
  stateText: ReactNode;
  /** 0..1, null for unknown size, undefined before transfer starts. */
  progress: number | null | undefined;
  tone?: TransferTone;
  /** Short metadata entries: size, speed, time left, peers. */
  meta?: (string | null | undefined | false)[];
  telemetry?: ReactNode;
  /** Full file size, ETA or waiting explanation, available on hover. */
  detail?: string;
  /** Extra line under the bar, for example an error message. */
  note?: ReactNode;
  actions?: ReactNode;
}

const BAR_VARIANT = {active: 'accent', paused: 'neutral', failed: 'error'} as const;

export function TransferRow({icon: Icon, name, stateText, progress, tone = 'active', meta = [], telemetry, detail, note, actions}: TransferRowProps) {
  const entries = meta.filter((entry): entry is string => Boolean(entry));
  const hasSize = progress != null && Number.isFinite(progress);
  return (
    <div {...stylex.props(styles.row)}>
      <span {...stylex.props(styles.icon)} aria-hidden="true">
        <Icon size={20} strokeWidth={1.75} />
      </span>
      <div {...stylex.props(styles.body)} title={detail}>
        <div {...stylex.props(styles.titleLine)} title={name}>
          <Text type="label" weight="semibold" as="p" maxLines={2} wordBreak="break-word" xstyle={styles.title}>{name}</Text>
        </div>
        <div {...stylex.props(styles.stateLine)}>
          <Text type="supporting" color="secondary" xstyle={styles.stateText}>
            {stateText}
          </Text>
          {hasSize || telemetry ? <div data-transfer-metrics {...stylex.props(styles.telemetry)}>
            {hasSize ? <span {...stylex.props(styles.percent)} aria-label={`${formatPercent(progress)} complete`}><Badge variant="neutral" label={formatPercent(progress)} /></span> : null}
            {telemetry}
          </div> : null}
          {entries.length > 0 ? <ul {...stylex.props(styles.meta)}>{entries.map(entry => <li key={entry}>{entry}</li>)}</ul> : null}
        </div>
        {progress !== undefined && <div data-kozu-transfer-progress={hasSize ? tone : undefined} {...stylex.props(styles.progress)}><ProgressBar
          label={`${name} progress`}
          isLabelHidden
          value={hasSize ? Math.round((progress ?? 0) * 1000) / 10 : 0}
          max={100}
          isIndeterminate={!hasSize && tone === 'active'}
          variant={BAR_VARIANT[tone]}
        /></div>}
        {note ? (
          <Text type="supporting" as="p" xstyle={[styles.note, tone === 'failed' && styles.error]}>
            {note}
          </Text>
        ) : null}
      </div>
      {actions ? <div {...stylex.props(styles.actions)}>{actions}</div> : null}
    </div>
  );
}
