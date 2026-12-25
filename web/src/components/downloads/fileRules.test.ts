import {describe, expect, it} from 'vitest';
import {draftFromRules, emptyFileRules, filterKey, matchesFileRules, parseFileRules, selectionFromFilters, sizePreview} from './fileRules';
import type {TorrentFile} from '../../api/types';
const file = (path: string, size: number, kind: TorrentFile['kind'] = 'video'): TorrentFile => ({index: 0, path, size, kind, selected: false});
describe('torrent file rules', () => {
  it('combines types, alternative names, exclusions and inclusive sizes', () => {
    const {rules, error} = parseFileRules({...emptyFileRules, enabled: true, include: 'Jane Doe, Álex Smith', exclude: 'trailer', minimum: '.1', maximum: '.2'}, ['video']);
    expect(error).toBeUndefined();
    expect(matchesFileRules(file('CAST/JANE.DOE/film.mkv', 100000), rules!)).toBe(true);
    expect(matchesFileRules(file('Álex_Smith/film.mp4', 200000), rules!)).toBe(true);
    for (const f of [file('Jane Doe/trailer.mkv', 150000), file('Other/film.mkv', 150000), file('Jane Doe/pic.jpg', 150000, 'image'), file('Jane Doe/film.mkv', 99999), file('Jane Doe/film.mkv', 200001)]) expect(matchesFileRules(f, rules!)).toBe(false);
    expect(parseFileRules(draftFromRules(rules), ['video']).rules).toEqual(rules);
  });
  it('rejects invalid rules instead of accidentally selecting files', () => {
    for (const draft of [{minimum: '-1'}, {minimum: 'NaN'}, {minimum: '1e5'}, {minimum: '2', maximum: '1'}, {include: '...'}, {include: 'a\nb'}, {maximum: '99999999999999999999'}]) expect(parseFileRules({...emptyFileRules, ...draft, enabled: true}, ['video']).error).toBeTruthy();
    expect(parseFileRules({...emptyFileRules, enabled: true}, []).error).toBeTruthy();
    expect(parseFileRules({...emptyFileRules, include: 'Jane'}, [])).toEqual({});
  });
  it('accepts a decimal comma and rejects grouping or mixed separators', () => {
    const size = (minimum: string) => parseFileRules({...emptyFileRules, enabled: true, minimum}, ['video']);
    expect(size('1,25').rules?.min_size).toBe(1_250_000);
    expect(size(',5').rules?.min_size).toBe(500_000);
    for (const text of ['1,234.5', '1.000,5', '1,2,3', '1 000']) expect(size(text).error).toBeTruthy();
  });
  it('uses decimal GB and permits zero matches', () => {
    const {rules} = parseFileRules({...emptyFileRules, enabled: true, minimum: '1.25', unit: 'GB'}, ['video']);
    expect(rules?.min_size).toBe(1250000000);
    expect(matchesFileRules(file('film.mp4', 10), rules!)).toBe(false);
  });
  it('flags grouping lookalikes and previews the actual decimal bounds', () => {
    for (const separator of [',', '.']) {
      const draft = {...emptyFileRules, enabled: true, minimum: '1' + separator + '000', maximum: '2' + separator + '345'};
      expect(sizePreview(draft)).toEqual({ambiguous: true, text: 'minimum 1 MB · maximum 2.345 MB (2345 KB)'});
      expect(parseFileRules(draft, ['video']).rules).toMatchObject({min_size: 1_000_000, max_size: 2_345_000});
    }
    expect(sizePreview({...emptyFileRules, minimum: '0,001', maximum: '1000', unit: 'GB'}))
      .toEqual({ambiguous: false, text: 'minimum 0.001 GB · maximum 1000 GB'});
    expect(sizePreview({...emptyFileRules, minimum: '1,000', maximum: '-1'})).toEqual({ambiguous: false, text: ''});
  });
  it('round trips one byte and the largest safe threshold without losing precision', () => {
    const draft = draftFromRules({min_size: 1, max_size: Number.MAX_SAFE_INTEGER});
    expect(sizePreview(draft).text).toBe('minimum 0.000001 MB · maximum 9007199254.740991 MB');
    expect(parseFileRules(draft, ['video']).rules).toMatchObject({min_size: 1, max_size: Number.MAX_SAFE_INTEGER});
    expect(parseFileRules({...draft, maximum: '9007199254.740992'}, ['video']).error).toBeTruthy();
  });
});

describe('live torrent selection', () => {
  it('compares normalized filter terms, unordered types and exact bytes, including no types', () => {
    const draft = {...emptyFileRules, minimum: '1500', include: 'Part.One, Preview', exclude: 'Sample'};
    const applied = filterKey(draft, ['video', 'subtitle']);
    expect(applied).not.toBeNull();
    expect(filterKey({...draft, minimum: '1,5', unit: 'GB', include: 'preview, PART ONE, Preview', exclude: ' sample '},
      ['subtitle', 'video'])).toBe(applied);
    expect(filterKey({...draft, minimum: '1500.000001'}, ['video', 'subtitle'])).not.toBe(applied);
    expect(filterKey(draft, [])).not.toBe(applied);
    expect(filterKey({...emptyFileRules, unit: 'GB'}, [])).toBe(filterKey(emptyFileRules, []));
    expect(filterKey({...draft, maximum: '1'}, [])).toBeNull();
    expect(filterKey({...draft, include: '...'}, ['video'])).toBeNull();
  });
  it('identifies the first invalid field without replacing manual choices', () => {
    for (const [draft, field] of [
      [{minimum: '1,2,3', maximum: '-1'}, 'minimum'], [{maximum: '-1'}, 'maximum'],
      [{minimum: '2', maximum: '1'}, 'maximum'], [{include: '...'}, 'include'], [{exclude: '...'}, 'exclude'],
    ] as const) {
      const result = selectionFromFilters([], {...emptyFileRules, ...draft}, []);
      expect(result).toMatchObject({field, error: expect.any(String)});
      expect(result.selected).toBeUndefined();
    }
  });
  it('returns exact indices for Filter and leaves the selection intact for invalid rules', () => {
    const files = [
      {...file('Film/feature.mkv', 8_000_000_000), index: 2},
      {...file('Film/sample.mp4', 50_000_000), index: 4},
      {...file('Film/English.srt', 54_000, 'subtitle'), index: 5},
    ];
    expect(selectionFromFilters(files, {...emptyFileRules, minimum: '1', unit: 'GB'}, ['video', 'subtitle']).selected).toEqual(new Set([2]));
    expect(selectionFromFilters(files, {...emptyFileRules, minimum: '1', maximum: '.5', unit: 'GB'}, ['video']).selected).toBeUndefined();
    expect(selectionFromFilters(files, emptyFileRules, [])).toEqual({selected: new Set()});
    expect(selectionFromFilters(files, {...emptyFileRules, minimum: '-1'}, []).error).toBeTruthy();
    expect(selectionFromFilters(files, {...emptyFileRules, exclude: '...'}, []).error).toBeTruthy();
    expect(selectionFromFilters(files, {...emptyFileRules, include: 'missing'}, ['video']).selected).toEqual(new Set());
    expect(selectionFromFilters(files, emptyFileRules, ['subtitle']).selected).toEqual(new Set([5]));
  });
});
