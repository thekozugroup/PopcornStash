import {Selector} from '@astryxdesign/core/Selector';
import {Text} from '@astryxdesign/core/Text';
import {Film, Image} from 'lucide-react';
import {useSearchParams} from 'react-router';
import {useLibraries} from '../app/LibrariesProvider';
import {PageHeader} from '../components/PageHeader';
import {EmptyPanel} from '../components/EmptyPanel';
import {ItemGridView} from '../components/library/ItemGridView';
import {placeholderIcon} from '../components/library/placeholderIcon';
import './SearchPage.css';

export default function SearchPage() {
  const {libraries} = useLibraries();
  const [params, setParams] = useSearchParams();
  const library = params.get('library') ?? '';
  return <div className="search-page">
    <ItemGridView config={{
      renderHeader: noMatches => (
        <PageHeader title="Search" status={
          <span data-search-status="" role="status">
            {noMatches && <Text type="supporting" color="secondary">0 results</Text>}
          </span>
        } />
      ),
      scope: {library_id: library || undefined, include_inbox: !library},
      label: 'Search',
      searchScope: (
        <Selector
          label="Search in"
          isLabelHidden
          width="100%"
          value={library}
          renderValue={library ? undefined : option => (
            <>
              <span data-full-scope="">{option.label}</span>
              <span data-short-scope="">All + Inbox</span>
            </>
          )}
          options={[{value: '', label: 'All libraries and Inbox'}, ...(libraries ?? []).map(l => ({value: l.id, label: l.name}))]}
          onChange={value => setParams(current => {
            const next = new URLSearchParams(current);
            if (value) next.set('library', value);
            else next.delete('library');
            return next;
          })}
        />
      ),
      noun: 'files',
      shape: 'frame',
      sortOptions: [{value: 'title', label: 'Title'}, {value: 'added', label: 'Recently added'}],
      defaultSort: 'title',
      placeholderFor: item => placeholderIcon(item) ?? (item.kind === 'photo' ? Image : Film),
      empty: <EmptyPanel title="No files here yet" description="New files appear here after they are indexed." />,
    }} />
  </div>;
}
