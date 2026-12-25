/**
 * Page heading block: the page's h1, a one-line subtitle, and at most one
 * primary action plus quiet secondary actions on the trailing edge (or
 * under the subtitle when the action is the page's only way forward, as on
 * "not found" pages). Also sets the document title.
 */
import * as stylex from '@stylexjs/stylex';
import {Heading} from '@astryxdesign/core/Heading';
import {Text} from '@astryxdesign/core/Text';
import {useEffect, type ReactNode} from 'react';

const styles = stylex.create({
  header: {
    display: 'flex',
    flexWrap: 'wrap',
    alignItems: 'flex-start',
    justifyContent: 'space-between',
    columnGap: 24,
    rowGap: 16,
    marginBottom: {default: 24, '@media (max-width: 799px)': 16},
  },
  title: {
    minHeight: 48,
    display: 'flex',
    alignItems: 'center',
    fontSize: {default: 'clamp(2rem, 2.5vw, 2.125rem)', '@media (max-width: 799px)': 'clamp(1.375rem, 1.125rem + 3.75vw, 1.875rem)'},
    overflowWrap: 'anywhere',
  },
  copy: {
    display: 'flex',
    flexDirection: 'column',
    gap: 8,
    minWidth: 0,
    flex: '1 1 320px',
  },
  inlineHeader: {
    marginBottom: {default: 24, '@media (max-width: 799px)': 16, '@media (min-width: 480px) and (max-width: 799px) and (max-height: 440px)': 8},
  },
  compactCopy: {
    flexBasis: 0,
    overflowWrap: 'anywhere',
    flexDirection: {default: 'column', '@media (min-width: 480px) and (max-width: 799px) and (max-height: 440px)': 'row'},
    flexWrap: 'wrap',
    alignItems: {default: 'stretch', '@media (min-width: 480px) and (max-width: 799px) and (max-height: 440px)': 'center'},
    columnGap: 12,
  },
  statusCopy: {flexBasis: 'max-content'},
  statusHeader: {columnGap: 8, rowGap: 0, alignItems: 'center'},
  status: {display: 'flex', minWidth: 0},
  // "pretty" keeps a lone word off the last line without narrowing the block
  // (balance would, and would break paths like /family-photos early).
  subtitle: {
    maxWidth: '58ch',
    lineHeight: 1.5,
    textWrap: 'pretty',
  },
  actionsBelow: {
    marginTop: 12,
  },
  actions: {
    display: 'flex',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: 8,
  },
});

export interface PageHeaderProps {
  title: string;
  subtitle?: ReactNode;
  /** A short, passive status. Wrap it before breaking the title. */
  status?: ReactNode;
  /** Trailing actions. Keep to one primary action per view. */
  actions?: ReactNode;
  /** Keep a small pair of icon actions alongside the heading on compact screens. */
  keepActionsInline?: boolean;
  /** Overrides the document title (defaults to `title`). */
  documentTitle?: string;
  /** Content between the subtitle and the actions column, such as a status tag. */
  children?: ReactNode;
  /** Put the actions under the subtitle instead of on the trailing edge. */
  isActionBelow?: boolean;
}

export function useDocumentTitle(title: string | null | undefined) {
  useEffect(() => {
    document.title = title ? `${title} · PopcornStash` : 'PopcornStash';
  }, [title]);
}

export function PageHeader({title, subtitle, actions, status, documentTitle, children, isActionBelow = false, keepActionsInline = false}: PageHeaderProps) {
  useDocumentTitle(documentTitle ?? title);
  const actionBlock = actions ? (
    <div {...stylex.props(styles.actions, isActionBelow && styles.actionsBelow)}>{actions}</div>
  ) : null;
  return (
    <div {...stylex.props(styles.header, keepActionsInline && styles.inlineHeader, status != null && styles.statusHeader)}>
      <div {...stylex.props(styles.copy, status != null && styles.statusCopy, keepActionsInline && styles.compactCopy)}>
        <Heading level={1} textWrap="pretty" xstyle={styles.title}>
          {title}
        </Heading>
        {subtitle ? (
          <Text as="p" type="body" color="secondary" xstyle={styles.subtitle}>
            {subtitle}
          </Text>
        ) : null}
        {children}
        {isActionBelow ? actionBlock : null}
      </div>
      {status ? <div {...stylex.props(styles.status)}>{status}</div> : null}
      {isActionBelow ? null : actionBlock}
    </div>
  );
}
