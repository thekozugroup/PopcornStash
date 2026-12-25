import type {InboxDecision, InboxResponse, ItemDetail, Library} from '../../api/types';
import {bulkReady, matchingInbox} from './bulk';
import {draftFromItem, resolveTarget, suggestedTarget, targetChoices, targetValue, type Target, type TargetValue} from './places';

interface InboxChoices {
  downloadFilter: string;
  typeFilter: string;
  reviewFilter: string;
  selected: ReadonlySet<string>;
  chosen: Record<string, TargetValue | null>;
  bulkTarget: string;
  isOwner: boolean;
}

/** Use the same filters and destination rules for the displayed rows and the final check. */
export function inboxView(inbox: InboxResponse, libraries: Library[], options: InboxChoices) {
  const {downloadFilter, typeFilter, reviewFilter, selected, chosen, bulkTarget, isOwner} = options;
  const choicesOf = (item: ItemDetail) => targetChoices(item, libraries, isOwner);
  const targetOf = (item: ItemDetail): TargetValue | null => {
    const choices = choicesOf(item).map(targetValue);
    const picked = chosen[item.id];
    if (picked !== undefined && (picked === null || choices.includes(picked))) return picked;
    const suggested = suggestedTarget(item, libraries);
    if (suggested && choices.includes(suggested)) return suggested;
    return choices.length === 1 ? (choices[0] ?? null) : null;
  };
  const visibleItems = matchingInbox(reviewFilter === 'ignored' ? [] : inbox.items, downloadFilter, typeFilter);
  const visibleIgnored = matchingInbox(reviewFilter === 'waiting' ? [] : inbox.ignored ?? [], downloadFilter, typeFilter);
  const matching = [...visibleItems, ...visibleIgnored];
  const selection = matching.filter(item => selected.has(item.id));
  const ready = bulkReady(visibleItems, libraries, isOwner, targetOf);
  const selectionReady = bulkReady(selection, libraries, isOwner, item =>
    bulkTarget === 'rows' ? targetOf(item) : bulkTarget as TargetValue);
  return {libraries, choicesOf, targetOf, visibleItems, visibleIgnored, matching, selection, ready, selectionReady};
}

/** A plain Accept always names the destination shown to the person. */
export function acceptDecision(target: Target): InboxDecision {
  return target.library
    ? {action: 'accept', place: 'library', library_id: target.library.id}
    : {action: 'accept', place: 'other_files'};
}

export type BulkAction = 'all' | 'selected' | 'trash';

/** Copy the request data. Only file identity, filing details and destination access affect consent. */
export function reviewBatch(kind: BulkAction, view: ReturnType<typeof inboxView>) {
  const rows = kind === 'all' ? view.visibleItems : view.selection;
  const targets = kind === 'all' ? view.ready : view.selectionReady;
  const values = new Map(targets.map(({item, value}) => [item.id, value]));
  const files = new Map<string, string>();
  const moves: {id: string; decision: InboxDecision}[] = [];
  for (const item of rows) {
    const target = kind === 'trash' ? null : resolveTarget(values.get(item.id) ?? null, view.libraries);
    const library = target?.library;
    if (target) moves.push({id: item.id, decision: acceptDecision(target)});
    files.set(item.id, JSON.stringify([
      item.rel_path, item.title, item.size, item.kind, item.status, item.source_download_id, item.added_at,
      kind === 'trash' ? null : [
        draftFromItem(item), item.suggestion?.episode_title ?? item.episode_title,
        item.suggestion?.destination, item.suggestion?.taken_local ?? item.taken_local,
        target?.place, library?.id, library?.name, library?.folder, library?.content_type, library?.structure,
        library?.folder_state, library?.visibility, library?.member_ids?.slice().sort(),
      ],
    ]));
  }
  return {kind, files, moves, unchosen: rows.length - moves.length};
}

export type BulkReview = ReturnType<typeof reviewBatch>;

export function sameReview(before: BulkReview, after: BulkReview): boolean {
  return before.kind === after.kind && before.files.size === after.files.size &&
    [...before.files].every(([id, key]) => after.files.get(id) === key);
}
