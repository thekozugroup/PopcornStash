import {describe, expect, it} from 'vitest';
import type {ItemDetail, Library} from '../../api/types';
import {inboxView, reviewBatch, sameReview, type BulkAction} from './bulkReview';

const first = {id: 'a', name: 'First', content_type: 'video', structure: 'one_offs', visibility: 'everyone'} as Library;
const second = {...first, id: 'b', name: 'Second'};
const file = (id: string) => ({
  id, kind: 'video', title: id, rel_path: `Inbox/${id}.mp4`, status: 'needs_review', source_download_id: 'test',
  suggestion: {place: 'library', library_id: first.id, title: id, category: 'movie'},
} as ItemDetail);
const one = file('one');
const two = file('two');
const options = {
  downloadFilter: 'test', typeFilter: 'video', reviewFilter: 'all', isOwner: true,
  chosen: {}, selected: new Set([one.id]), bulkTarget: 'rows',
};
const batch = (kind: BulkAction, items = [one, two], libraries = [first, second]) =>
  reviewBatch(kind, inboxView({items, ignored: []}, libraries, options));

describe('Inbox confirmation', () => {
  it('rejects arrivals, removals and equal-count replacements within the waiting filters', () => {
    const before = batch('all');
    const three = file('three');
    expect(sameReview(before, batch('all', [one, two, three]))).toBe(false);
    expect(sameReview(before, batch('all', [one]))).toBe(false);
    expect(sameReview(before, batch('all', [one, three]))).toBe(false);
    const filtered = inboxView({
      items: [one, two, {...three, source_download_id: 'elsewhere'}, {...file('four'), kind: 'photo'}],
      ignored: [file('five')],
    }, [first, second], options);
    expect(sameReview(before, reviewBatch('all', filtered))).toBe(true);
  });

  it('checks the file and proposed title even when its ID and destination stay the same', () => {
    const before = batch('selected');
    for (const changed of [
      {...one, title: 'Changed'},
      {...one, rel_path: 'Inbox/changed.mp4'},
      {...one, suggestion: {...one.suggestion!, title: 'Changed'}},
      {...one, suggestion: {...one.suggestion!, library_id: second.id}},
    ]) {
      expect(sameReview(before, batch('selected', [changed]))).toBe(false);
    }
  });

  it('requires review when a destination disappears, changes name or changes audience', () => {
    const before = batch('all');
    expect(sameReview(before, batch('all', [one, two], [second]))).toBe(false);
    expect(sameReview(before, batch('all', [one, two], [{...first, name: 'Changed'}]))).toBe(false);
    expect(sameReview(before, batch('all', [one, two], [{...first, visibility: 'selected'}]))).toBe(false);
  });

  it('keeps reviewed row and bulk overrides separate, including selected ignored files', () => {
    const view = inboxView({items: [two], ignored: [one]}, [first, second], {
      ...options, chosen: {two: 'other_files'}, bulkTarget: 'lib:b',
    });
    expect(reviewBatch('all', view).moves).toEqual([{id: 'two', decision: {action: 'accept', place: 'other_files'}}]);
    const selected = reviewBatch('selected', view);
    expect(selected.moves).toEqual([{id: 'one', decision: {action: 'accept', place: 'library', library_id: 'b'}}]);
    expect(sameReview(selected, batch('selected'))).toBe(false);
  });

  it('blocks a shortened or replaced Trash selection, ignoring unselected arrivals', () => {
    const before = batch('trash');
    expect([...before.files.keys()]).toEqual(['one']);
    expect(sameReview(before, batch('trash', [two]))).toBe(false);
    expect(sameReview(before, batch('trash', [{...one, size: 100}, two]))).toBe(false);
    expect(sameReview(before, batch('trash', [one, two, file('three')]))).toBe(true);
  });

  it('ignores playback progress, library counts and list order', () => {
    const progress = {position_s: 8, duration_s: 100, finished: false};
    const after = batch('all', [two, {...one, progress}], [second, {...first, item_count: 15}]);
    expect(sameReview(batch('all'), after)).toBe(true);
  });
});
