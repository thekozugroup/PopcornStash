import type {TorrentFile, TorrentFileKind, TorrentFileRules} from '../../api/types';

export interface FileRuleDraft {enabled: boolean; include: string; exclude: string; minimum: string; maximum: string; unit: 'MB' | 'GB'}
export const emptyFileRules: FileRuleDraft = {enabled: false, include: '', exclude: '', minimum: '', maximum: '', unit: 'MB'};
const normalize = (value: string) => value.toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean).join(' ');
const names = (value: string) => value.split(',').map(s => s.trim()).filter(Boolean);

export function parseFileRules(draft: FileRuleDraft, fileTypes: TorrentFileKind[]): {rules?: TorrentFileRules; error?: string} {
  if (!draft.enabled) return {};
  if (!fileTypes.length) return {error: 'Choose at least one file type for the rules.'};
  return parseFilters(draft, fileTypes);
}

export type FileRuleError = {field: 'minimum' | 'maximum' | 'include' | 'exclude'; error: string};

// Preview and Filter must agree down to the byte, even for fractional GB.
function sizeBytes(text: string, unit: FileRuleDraft['unit']) {
  const decimal = text.trim().replace(',', '.');
  if (!decimal) return undefined;
  if (!/^(?:\d+(?:\.\d*)?|\.\d+)$/.test(decimal)) return NaN;
  const [whole = '', fraction = ''] = decimal.split('.');
  const places = unit === 'GB' ? 9 : 6;
  return Number(whole + fraction.padEnd(places, '0').slice(0, places)) + (Number(fraction[places]) >= 5 ? 1 : 0);
}

function sizeText(bytes: number, unit: FileRuleDraft['unit']) {
  const places = unit === 'GB' ? 9 : 6;
  const digits = String(bytes).padStart(places + 1, '0');
  return (digits.slice(0, -places) + '.' + digits.slice(-places)).replace(/\.?0+$/, '');
}

function parseSizes(draft: FileRuleDraft): {minimum?: number; maximum?: number} | FileRuleError {
  const min = sizeBytes(draft.minimum, draft.unit), max = sizeBytes(draft.maximum, draft.unit);
  const error = 'Enter zero or a positive size without thousands separators.';
  if (min !== undefined && !Number.isSafeInteger(min)) return {field: 'minimum', error};
  if (max !== undefined && !Number.isSafeInteger(max)) return {field: 'maximum', error};
  if (min !== undefined && max !== undefined && min > max) return {field: 'maximum', error: 'Maximum size must be at least the minimum size.'};
  return {minimum: min, maximum: max};
}

export function sizePreview(draft: FileRuleDraft) {
  const sizes = parseSizes(draft);
  if ('error' in sizes) return {text: '', ambiguous: false};
  const limits: string[] = [];
  let ambiguous = false;
  for (const key of ['minimum', 'maximum'] as const) {
    const text = draft[key].trim();
    const bytes = sizes[key];
    if (bytes === undefined) continue;
    // A single group of three digits can look like a thousands separator in either locale.
    const grouped = /^[1-9]\d{0,2}[.,]\d{3}$/.test(text);
    ambiguous ||= grouped;
    const amount = sizeText(bytes, draft.unit);
    const smaller = draft.unit === 'GB' ? `${bytes / 1_000_000} MB` : `${bytes / 1000} KB`;
    const equivalent = grouped && amount.includes('.') ? ` (${smaller})` : '';
    limits.push(`${key} ${amount} ${draft.unit}${equivalent}`);
  }
  return {text: limits.join(' · '), ambiguous};
}

function parseFilters(draft: FileRuleDraft, fileTypes: TorrentFileKind[]): {rules: TorrentFileRules} | FileRuleError {
  const sizes = parseSizes(draft);
  if ('error' in sizes) return sizes;
  const include = names(draft.include), exclude = names(draft.exclude);
  for (const [field, list] of [['include', include], ['exclude', exclude]] as const) {
    if (list.length > 32 || list.some(s => !normalize(s) || new TextEncoder().encode(s).length > 128 || /\p{Cc}/u.test(s))) {
      return {field, error: 'Use up to 32 names per field, each up to 128 bytes and containing letters or numbers.'};
    }
  }
  return {rules: {file_types: fileTypes, name_contains: include, name_excludes: exclude, min_size: sizes.minimum, max_size: sizes.maximum}};
}

export function draftFromRules(rules?: TorrentFileRules | null): FileRuleDraft {
  return rules ? {enabled: true, include: (rules.name_contains ?? []).join(', '), exclude: (rules.name_excludes ?? []).join(', '), minimum: rules.min_size == null ? '' : sizeText(rules.min_size, 'MB'), maximum: rules.max_size == null ? '' : sizeText(rules.max_size, 'MB'), unit: 'MB'} : {...emptyFileRules};
}

// Compare the rules, never their current matches. Invalid drafts must stay pending.
export function filterKey(draft: FileRuleDraft, types: TorrentFileKind[]) {
  const parsed = parseFilters(draft, types);
  if ('error' in parsed) return null;
  const {min_size, max_size, name_contains, name_excludes} = parsed.rules;
  const terms = (list: string[] = []) => [...new Set(list.map(normalize))].sort();
  return JSON.stringify([[...new Set(types)].sort(), min_size, max_size, terms(name_contains), terms(name_excludes)]);
}

export function matchesFileRules(file: TorrentFile, rules: TorrentFileRules): boolean {
  const path = normalize(file.path);
  return (!rules.file_types || rules.file_types.includes(file.kind))
    && (rules.min_size == null || file.size >= rules.min_size) && (rules.max_size == null || file.size <= rules.max_size)
    && (!rules.name_contains?.length || rules.name_contains.some(s => path.includes(normalize(s))))
    && !rules.name_excludes?.some(s => path.includes(normalize(s)));
}

/** Opening preserves server choices. Only the explicit Filter action calls this. */
export function selectionFromFilters(files: TorrentFile[], draft: FileRuleDraft, types: TorrentFileKind[]): {selected: Set<number>; error?: never} | (FileRuleError & {selected?: never}) {
  const parsed = parseFilters(draft, types);
  if ('error' in parsed) return parsed;
  const {rules} = parsed;
  if (!types.length) return {selected: new Set()};
  return {selected: new Set(files.filter(file => matchesFileRules(file, rules)).map(file => file.index))};
}
