import {describe, expect, it} from 'vitest';
import {ApiError} from '../../api/client';
import type {Download} from '../../api/types';
import {activeStateWords, canPause, canRetry, downloadActionError, fetchingTorrentDetails, finishedOutcome, transferReadings} from './downloadText';

const magnet: Download = {
  id: 'fixture', kind: 'torrent', name: 'Metadata fixture', source: 'magnet:?xt=urn:btih:fixture',
  state: 'downloading', progress: 0, total_bytes: null, done_bytes: 0,
  down_bps: 0, up_bps: 0, peers: null, eta_s: null, error: null,
  created_at: 0, completed_at: null, item_ids: [], destinations: [],
};

it('distinguishes a parked upload from a pausable download', () => {
  const pending: Download = {...magnet, kind: 'upload', state: 'queued', done_bytes: 4, total_bytes: 4};
  expect(activeStateWords(pending)).toBe('Finishing upload');
  expect(transferReadings(pending)).toEqual({showTelemetry: false, progress: null});
  expect(canPause(pending)).toBe(false);
});

describe('torrent waiting states', () => {
  it('hides idle zeros but keeps paused progress', () => {
    const review: Download = {...magnet, state: 'paused', error: 'Ready to choose files.', total_bytes: 100, peers: 0};
    expect(activeStateWords(review)).toBe('Ready to choose files');
    expect(transferReadings(review)).toStrictEqual({showTelemetry: false, progress: undefined});
    expect(transferReadings({...magnet, state: 'queued'})).toStrictEqual({showTelemetry: false, progress: undefined});
    expect(transferReadings({...review, error: null, done_bytes: 25, progress: 0.25})).toEqual({showTelemetry: false, progress: 0.25});
  });

  it('keeps live zeros during discovery, stalls and seeding', () => {
    expect(transferReadings(magnet)).toEqual({showTelemetry: true, progress: null});
    expect(transferReadings({...magnet, total_bytes: 100, peers: 0})).toEqual({showTelemetry: true, progress: 0});
    expect(transferReadings({...magnet, state: 'seeding', progress: 1})).toEqual({showTelemetry: true, progress: 1});
    expect(transferReadings({...magnet, state: 'paused', peers: 1}).showTelemetry).toBe(true);
  });

  it('explains missing metadata and respects pause and queue states', () => {
    expect(fetchingTorrentDetails(magnet)).toBe(true);
    expect(activeStateWords(magnet)).toBe('Fetching torrent details');
    expect(activeStateWords({...magnet, error: 'Checking downloaded files.'})).toBe('Checking downloaded files');
    expect(activeStateWords({...magnet, state: 'paused'})).toBe('Paused');
    expect(activeStateWords({...magnet, state: 'queued', error: 'Waiting for the VPN.'})).toBe('Waiting for the VPN.');
    expect(fetchingTorrentDetails({...magnet, kind: 'http'})).toBe(false);
  });

  it('shows peer discovery after metadata and transfer when bytes are arriving', () => {
    expect(activeStateWords({...magnet, total_bytes: 1024})).toBe('Looking for peers');
    expect(activeStateWords({...magnet, total_bytes: 1024, peers: 0, down_bps: 100})).toBe('Downloading');
    expect(activeStateWords({...magnet, done_bytes: 100, down_bps: 100})).toBe('Downloading');
  });
});

describe('download recovery', () => {
  it('distinguishes a stale address from a temporary error and never replays a stripped link', () => {
    const link: Download = {...magnet, state: 'failed', kind: 'http', source: 'https://example.org/video'};
    for (const code of [404, 410]) {
      for (const error of [`The file is not on the server any more (${code}).`, `The server answered ${code}: the file is not there.`]) {
        const missing = {...link, error};
        expect(canRetry(missing)).toBe(false);
        expect(finishedOutcome(missing, () => undefined, false).text).toContain('Add a new link');
        expect(canRetry({...missing, kind: 'torrent'})).toBe(true);
      }
    }
    expect(canRetry({...link, source: link.source + '#redacted'})).toBe(false);
    expect(canRetry({...link, error: 'Stopped after 404 bytes.'})).toBe(true);
    expect(canRetry({...link, kind: 'upload'})).toBe(false);
  });

  it('names failed actions and preserves server reasons', () => {
    const reason = new ApiError('conflict', 'File selection changed.', 409);
    expect(downloadActionError('pause', reason)).toBe('Could not pause this download. File selection changed.');
    for (const action of ['resume', 'restart'] as const) {
      expect(downloadActionError(action, undefined)).toBe(`Could not ${action} this download. Refresh Downloads before trying again.`);
    }
  });

  it('matches recovery to the source when no reason is given', () => {
    const failure = (overrides: Partial<Download>) =>
      finishedOutcome({...magnet, state: 'failed', ...overrides}, () => undefined, false).text;
    expect(failure({})).toContain('Retry');
    expect(failure({kind: 'upload'})).toContain('original file');
    expect(failure({source: ''})).toContain('.torrent');
    expect(failure({kind: 'http', source: ''})).toContain('new link');
    expect(failure({error: 'No space left.'})).toBe('No space left.');
  });
});
