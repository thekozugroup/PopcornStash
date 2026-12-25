/**
 * Search, sort and the favourites filter above a library grid. Search waits
 * for a short pause in typing before it asks the server.
 */
import * as stylex from '@stylexjs/stylex';
import {HStack} from '@astryxdesign/core/Layout';
import {Selector} from '@astryxdesign/core/Selector';
import {TextInput} from '@astryxdesign/core/TextInput';
import {ToggleButton} from '@astryxdesign/core/ToggleButton';
import {ArrowDownAZ, CalendarArrowDown, Search, Star} from 'lucide-react';
import {useEffect, useState, type ReactNode} from 'react';

const styles = stylex.create({
  bar: {
    display: 'flex',
    flexWrap: 'wrap',
    alignItems: 'center',
    gap: 8,
    marginBottom: 20,
  },
  search: {
    flex: '1 1 260px',
    maxWidth: {default: 400, '@media (max-width: 640px)': 'none'},
    minWidth: 0,
  },
  scopedSearch: {
    maxWidth: 'none',
    flexBasis: {default: 240, '@media (max-width: 639px)': '100%'},
  },
  scope: {
    flex: {default: '0 1 232px', '@media (max-width: 639px)': '1 1 100%'},
    minWidth: 0,
  },
  controls: {
    display: 'flex',
    minWidth: 0,
    maxWidth: '100%',
    alignItems: 'center',
    gap: 8,
    flexWrap: 'wrap',
  },
  starFilled: {
    fill: 'currentColor',
  },
});

const SEARCH_DELAY_MS = 300;

export interface SortOption<T extends string> {
  value: T;
  label: string;
}

export interface LibraryToolbarProps<T extends string> {
  searchLabel: string;
  searchScope?: ReactNode;
  query: string;
  onQueryChange: (query: string) => void;
  sort: T;
  sortOptions: SortOption<T>[];
  onSortChange: (sort: T) => void;
  /** Omit to hide the favourites filter. */
  isFavoritesOnly?: boolean;
  onFavoritesOnlyChange?: (value: boolean) => void;
}

export function LibraryToolbar<T extends string>({
  searchLabel,
  searchScope,
  query,
  onQueryChange,
  sort,
  sortOptions,
  onSortChange,
  isFavoritesOnly,
  onFavoritesOnlyChange,
}: LibraryToolbarProps<T>) {
  const [draft, setDraft] = useState(query);
  const [sent, setSent] = useState(query);
  const [seenQuery, setSeenQuery] = useState(query);

  // The address changed from outside (back button, a cleared filter).
  if (query !== seenQuery) {
    setSeenQuery(query);
    if (query !== sent) {
      setDraft(query);
      setSent(query);
    }
  }

  useEffect(() => {
    if (draft.trim() === sent.trim()) return;
    const timer = setTimeout(() => {
      setSent(draft);
      onQueryChange(draft.trim());
    }, SEARCH_DELAY_MS);
    return () => clearTimeout(timer);
  }, [draft, sent, onQueryChange]);

  return (
    <div role="search" {...stylex.props(styles.bar)}>
      <div {...stylex.props(styles.search, Boolean(searchScope) && styles.scopedSearch)}>
        <TextInput
          label={searchLabel}
          isLabelHidden
          placeholder="Search"
          value={draft}
          onChange={setDraft}
          onEnter={() => {
            setSent(draft);
            onQueryChange(draft.trim());
          }}
          startIcon={Search}
          hasClear
          width="100%"
          autoComplete="off"
        />
      </div>
      {searchScope ? <HStack data-search-scope="" xstyle={styles.scope}>{searchScope}</HStack> : null}
      <div data-sort-controls="" {...stylex.props(styles.controls)}>
        <Selector
          label="Sort by"
          isLabelHidden
          options={sortOptions.map(option => ({value: option.value, label: option.label}))}
          value={sort}
          renderValue={searchScope ? option => {
            const Icon = option.value === 'added' ? CalendarArrowDown : ArrowDownAZ;
            return <>
              <span data-sort-icon="" title={option.label}><Icon size={18} strokeWidth={1.75} aria-label={option.label} /></span>
              <span data-sort-name="">{option.label}</span>
            </>;
          } : undefined}
          onChange={value => {
            const next = sortOptions.find(option => option.value === value);
            if (next) onSortChange(next.value);
          }}
        />
        {onFavoritesOnlyChange ? (
          <ToggleButton
            className="popcorn-filter"
            label="Favourites"
            tooltip="Favourites"
            isPressed={Boolean(isFavoritesOnly)}
            onPressedChange={pressed => onFavoritesOnlyChange(pressed)}
            icon={<Star size={16} strokeWidth={1.75} aria-hidden="true" />}
            pressedIcon={<Star size={16} strokeWidth={1.75} aria-hidden="true" {...stylex.props(styles.starFilled)} />}>
            <span data-favourites-label="">Favourites</span>
          </ToggleButton>
        ) : null}
      </div>
    </div>
  );
}
