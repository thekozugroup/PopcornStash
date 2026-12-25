/**
 * Items as a searchable, sortable grid with infinite scroll: a one-offs
 * library (posters or frames) or Other files. Search, sort and the
 * favourites filter live in the address so the back button returns to the
 * same view. The page header belongs to the page; this draws the toolbar,
 * the grid and its loading, error and empty states.
 */
import * as stylex from '@stylexjs/stylex';
import {Button} from '@astryxdesign/core/Button';
import {Text} from '@astryxdesign/core/Text';
import {type LucideIcon} from 'lucide-react';
import {useCallback, type ReactNode} from 'react';
import {useSearchParams} from 'react-router';
import type {Item, ItemSort, SortOrder} from '../../api/types';
import {watchedFraction} from '../../lib/format';
import {EmptyPanel} from '../EmptyPanel';
import {MediaGrid, MediaGridSkeleton} from '../MediaGrid';
import {MediaTile, type MediaShape} from '../MediaTile';
import {LibraryToolbar, type SortOption} from './LibraryToolbar';
import {LoadError} from './LoadError';
import {displayTitle, itemHref, itemMeta, thumbSources} from './libraryFormat';
import {useInfiniteScroll} from './useInfiniteScroll';
import {usePagedItems, type PagedItemsScope} from './usePagedItems';

const styles = stylex.create({
  searchActions: {
    display: 'flex',
    flexWrap: 'wrap',
    justifyContent: 'center',
    minWidth: 0,
    gap: 8,
  },
  more: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    gap: 12,
    marginTop: 28,
  },
  sentinel: {
    height: 1,
  },
  moreSkeleton: {
    marginTop: 28,
  },
});

/** The order each sort reads most naturally in. */
const SORT_ORDER: Record<ItemSort, SortOrder> = {
  added: 'desc',
  title: 'asc',
  taken: 'desc',
  size: 'desc',
};

export interface ItemGridConfig {
  scope: PagedItemsScope;
  /** The grid's accessible name (the library's name, "Other files"). */
  label: string;
  /** Global search keeps the scope picker available even in an empty library. */
  searchScope?: ReactNode;
  /** A compact page can surface a settled empty search above the fields. */
  renderHeader?: (noMatches: boolean) => ReactNode;
  shape: MediaShape;
  /** Plural noun in sentences: "videos", "files". */
  noun: string;
  sortOptions: SortOption<ItemSort>[];
  defaultSort: ItemSort;
  /** What an empty place shows (an EmptyPanel in the place's own words). */
  empty: ReactNode;
  /** Placeholder icon for an item without a thumbnail. */
  placeholderFor?: (item: Item) => LucideIcon | undefined;
}

export function ItemGridView({config}: {config: ItemGridConfig}) {
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const sortParam = params.get('sort') as ItemSort | null;
  const sort = config.sortOptions.some(option => option.value === sortParam) ? (sortParam as ItemSort) : config.defaultSort;
  const favoritesOnly = params.get('fav') === '1';

  const inLibrary = Boolean(config.scope.library_id && !config.searchScope);
  const update = useCallback(
    (change: Record<string, string | null>) => {
      setParams(
        current => {
          const next = new URLSearchParams(current);
          // Keep a legacy grid open when its last filter is cleared.
          if (inLibrary) next.set('view', 'all');
          for (const [key, value] of Object.entries(change)) {
            if (value === null || value === '') next.delete(key);
            else next.set(key, value);
          }
          return next;
        },
        {replace: true},
      );
    },
    [inLibrary, setParams],
  );

  const onQueryChange = useCallback((value: string) => update({q: value || null}), [update]);

  const list = usePagedItems({...config.scope, q, sort, order: SORT_ORDER[sort], favorite: favoritesOnly});
  const sentinel = useInfiniteScroll(list.loadMore, {
    enabled: list.hasMore && !list.isLoadingMore && !list.loadMoreError,
    resetKey: list.items.length,
  });

  const isFiltered = Boolean(q) || favoritesOnly;

  const isEmpty = !list.isLoading && !list.error && !list.isStale && list.items.length === 0;
  let body: ReactNode;
  if (list.isLoading) {
    body = <MediaGridSkeleton shape={config.shape} count={config.shape === 'poster' ? 18 : 12} />;
  } else if (list.error) {
    body = <LoadError title={`${config.label} could not be loaded`} error={list.error} onRetry={list.retry} />;
  } else if (isEmpty) {
    const searchFavorites = Boolean(config.searchScope && favoritesOnly);
    const clearSearch = <Button label="Clear search" variant="secondary" onClick={() => update({q: null})} />;
    body = q ? (
      <EmptyPanel
        title={q.length > 28 ? `No matching ${config.noun}` : `No ${config.noun} match “${q}”`}
        description={searchFavorites
          ? 'This search only includes your favourites.'
          : config.searchScope && config.scope.library_id
            ? 'Try another library or search for part of the name.'
            : 'Check the spelling, or search for part of the name.'}
        actions={searchFavorites ? (
          <div data-search-recovery="" {...stylex.props(styles.searchActions)}>
            <Button label="Turn off Favourites" variant="primary" onClick={() => update({fav: null})} />
            {clearSearch}
          </div>
        ) : clearSearch}
      />
    ) : favoritesOnly ? (
      <EmptyPanel
        title={`No favourite ${config.noun} yet`}
        description={`Open one of your ${config.noun} and choose Favourite to keep it here.`}
        actions={<Button label={`Show all ${config.noun}`} variant="secondary" onClick={() => update({fav: null})} />}
      />
    ) : (
      config.empty
    );
  } else {
    body = (
      <>
        <MediaGrid shape={config.shape} label={config.label} isBusy={list.isStale}>
          {list.items.map(item => {
            const thumb = thumbSources(item, list.versionOf(item.id));
            return (
              <MediaTile
                key={item.id}
                href={itemHref(item)}
                title={displayTitle(item)}
                showFullTitle={Boolean(config.searchScope)}
                meta={itemMeta(item)}
                imageSrc={thumb?.src}
                imageSrcSet={thumb?.srcSet}
                shape={config.shape}
                progress={watchedFraction(item.progress)}
                placeholderIcon={config.placeholderFor?.(item)}
              />
            );
          })}
        </MediaGrid>
        <div ref={sentinel} aria-hidden="true" {...stylex.props(styles.sentinel)} />
        {list.isLoadingMore ? (
          <div {...stylex.props(styles.moreSkeleton)}>
            <MediaGridSkeleton shape={config.shape} count={6} />
          </div>
        ) : null}
        {list.loadMoreError ? (
          <div {...stylex.props(styles.more)}>
            <Text as="p" type="supporting" color="secondary">
              {`More ${config.noun} could not be loaded.`}
            </Text>
            <Button label="Try again" variant="secondary" onClick={list.loadMore} />
          </div>
        ) : null}
      </>
    );
  }

  const hasItems = !isEmpty || isFiltered;

  return (
    <>
      {config.renderHeader?.(isEmpty && isFiltered)}
      {hasItems || config.searchScope ? (
        <LibraryToolbar
          searchLabel={config.searchScope ? 'Search titles and filenames' : `Search ${config.label}`}
          searchScope={config.searchScope}
          query={q}
          onQueryChange={onQueryChange}
          sort={sort}
          sortOptions={config.sortOptions}
          onSortChange={value => update({sort: value === config.defaultSort ? null : value})}
          isFavoritesOnly={favoritesOnly}
          onFavoritesOnlyChange={value => update({fav: value ? '1' : null})}
        />
      ) : null}
      {body}
    </>
  );
}
