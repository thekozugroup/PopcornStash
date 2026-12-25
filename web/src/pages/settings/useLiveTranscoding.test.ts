import {afterEach, describe, expect, it, vi} from 'vitest';
import {ApiError, libraries} from '../../api/client';
import type {ConversionPolicy, ConversionView, Library} from '../../api/types';
import {accessLost, canClear, canRetry, checkLibrary, confirmation, isActive, isFresh, percent, storageSummary, writeConversion} from './useLiveTranscoding';

const policy: ConversionPolicy = {enabled: true, codec: 'av1', quality: 'balanced', compute: 'auto'};
const scope = {id: 'demo', name: 'Demo', policy};

describe('conversion decisions', () => {
  afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

  it('identifies the library, irreversible replacement and scope before enabling', () => {
    const prompt = confirmation(scope.name, policy);
    expect(prompt.title).toMatch(/permanently replace originals/i);
    expect(prompt.description).toMatch(/cannot undo.*Demo.*existing videos and new imports.*AV1.*smaller, verified/i);
    expect(confirmation(scope.name, {...policy, enabled: false}).description).toMatch(/stop active.*Demo.*completed replacements will remain/i);
  });

  it('checks the current name and policy again when confirming', async () => {
    vi.spyOn(libraries, 'get').mockResolvedValueOnce({id: scope.id, name: 'Renamed'} as Library).mockResolvedValue({id: scope.id, name: scope.name} as Library);
    vi.spyOn(libraries, 'conversion').mockResolvedValue({policy} as ConversionView);
    expect(await checkLibrary('different', scope)).toBe(false);
    expect(await checkLibrary('demo', scope)).toBe(false);
    expect(await checkLibrary('demo', {...scope, policy: {...policy, compute: 'cpu'}})).toBe(false);
    expect(await checkLibrary('demo', scope)).toBe(true);
  });

  it('checks the reviewed token even when a policy changed away and back', async () => {
    const old = 'a'.repeat(64);
    const current = 'b'.repeat(64);
    const summary = vi.spyOn(libraries, 'get');
    vi.spyOn(libraries, 'conversion').mockResolvedValue({policy, library_name: scope.name, policy_token: current} as ConversionView);
    expect(await checkLibrary('demo', {...scope, policy_token: old})).toBe(false);
    expect(await checkLibrary('demo', {...scope, policy_token: current})).toBe(true);
    expect(summary).not.toHaveBeenCalled();
  });

  it('accepts a new revision for the exact saved policy but not for a retry', async () => {
    const reviewed = {...scope, policy_token: 'a'.repeat(64)};
    const draft = {...policy, enabled: false};
    const response = {library_name: scope.name, policy_token: 'b'.repeat(64), policy: draft} as ConversionView;
    vi.spyOn(libraries, 'saveConversion').mockResolvedValue(response);
    vi.spyOn(libraries, 'retryConversion').mockResolvedValue({...response, policy});
    await expect(writeConversion(reviewed, draft)).resolves.toMatchObject({name: scope.name, policy: draft});
    await expect(writeConversion(reviewed, 'retry')).rejects.toThrow(/changed/);
  });

  it.each(['save', 'retry'] as const)('rejects a successful %s for another policy, name or library', async action => {
    const reviewed = {...scope, policy_token: 'a'.repeat(64)};
    const change = action === 'retry' ? 'retry' : {...policy, enabled: false};
    const response = {library_name: scope.name, policy_token: reviewed.policy_token,
      policy: change === 'retry' ? policy : change} as ConversionView;
    const write = action === 'retry' ? vi.spyOn(libraries, 'retryConversion') : vi.spyOn(libraries, 'saveConversion');
    for (const mismatch of [{policy: {...response.policy, quality: 'small' as const}}, {library_name: 'Renamed'},
      {library_id: 'different'}, {id: 'different'}, {policy_token: undefined}]) {
      write.mockResolvedValueOnce({...response, ...mismatch});
      await expect(writeConversion(reviewed, change)).rejects.toThrow();
    }
  });

  it.each(['save', 'retry'] as const)('checks the legacy library ID and name again after %s', async action => {
    const change = action === 'retry' ? 'retry' : {...policy, enabled: false};
    const write = action === 'retry' ? vi.spyOn(libraries, 'retryConversion') : vi.spyOn(libraries, 'saveConversion');
    write.mockResolvedValue({policy: change === 'retry' ? policy : change} as ConversionView);
    const get = vi.spyOn(libraries, 'get');
    for (const library of [{id: 'different', name: scope.name}, {id: scope.id, name: 'Renamed'}]) {
      get.mockResolvedValueOnce(library as Library);
      await expect(writeConversion(scope, change)).rejects.toThrow();
    }
    get.mockResolvedValueOnce({id: scope.id, name: scope.name} as Library);
    await expect(writeConversion(scope, change)).resolves.toMatchObject({name: scope.name});
  });

  it('bounds every write and attaches the reviewed token only to guarded changes', async () => {
    const token = 'b'.repeat(64);
    const fetchMock = vi.fn(async (_url: string, _init: RequestInit) => Response.json({policy}));
    vi.stubGlobal('fetch', fetchMock);
    const timer = vi.spyOn(AbortSignal, 'timeout');
    await libraries.saveConversion('demo', policy, token);
    await libraries.retryConversion('demo', token);
    await libraries.clearConversionActivity('demo');
    await libraries.clearTranscodingActivity();
    await libraries.saveConversion('legacy', policy);
    expect(fetchMock.mock.calls).toHaveLength(5);
    for (const [index, [, init]] of fetchMock.mock.calls.entries()) {
      expect(new Headers(init.headers).get('X-Stash-Policy-Token')).toBe(index < 2 ? token : null);
      expect(init.signal).toBe(timer.mock.results[index]?.value);
      expect(timer.mock.calls[index]).toEqual([15000]);
    }
    expect(JSON.parse(String(fetchMock.mock.calls[0]?.[1].body))).toEqual(policy);
  });

  it('only retries with fresh, enabled, unchanged settings', () => {
    const off = {...policy, enabled: false};
    expect(canRetry(policy, {...policy}, false)).toBe(true);
    expect(canRetry(policy, policy, true)).toBe(false);
    expect(canRetry(off, off, false)).toBe(false);
    for (const change of [off, {codec: 'hevc'}, {quality: 'small'}, {compute: 'cpu'}] as const) {
      expect(canRetry(policy, {...policy, ...change}, false)).toBe(false);
    }
  });

  it('keeps running jobs out of history and blocks clearing stale or active-only activity', () => {
    const jobs = ['complete', 'verifying', 'publishing', 'failed', 'encoding'].map(state => ({state}));
    const active = jobs.filter(isActive);
    expect(active.map(job => job.state)).toEqual(['verifying', 'publishing', 'encoding']);
    expect(canClear(active, false)).toBe(false);
    expect(canClear(jobs, true)).toBe(false);
    expect(canClear(jobs, false)).toBe(true);
  });

  it('expires old snapshots and drops private labels after access loss', () => {
    expect(isFresh(0, 1)).toBe(false);
    expect(isFresh(1, 10001)).toBe(true);
    expect(isFresh(1, 10002)).toBe(false);
    for (const status of [401, 403, 404]) expect(accessLost(new ApiError('unknown', '', status))).toBe(true);
    expect(accessLost(new ApiError('unknown', '', 503))).toBe(false);
  });
});

describe('storage readout', () => {
  it('fills the bar with current bytes and separately names verified savings', () => {
    const summary = storageSummary({videos: 2, original_bytes: 8000, current_bytes: 6000, saved_bytes: 2000, percent: 25});
    expect(summary).toEqual({current: 75, usage: 'Using 6 KB of 8 KB', savings: '2 KB saved (25%)'});
  });

  it('handles empty libraries and avoids rounding small savings or remaining files away', () => {
    const empty = storageSummary({videos: 0, original_bytes: 0, current_bytes: 0, saved_bytes: 0, percent: 0});
    expect(empty).toEqual({current: 0, usage: 'Using 0 B of 0 B', savings: '0 B saved (0%)'});
    expect(percent(0.001)).toBe('<' + percent(0.1));
    expect(percent(99.999)).toBe('>' + percent(99.9));
  });
});
