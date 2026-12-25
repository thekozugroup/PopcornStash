/**
 * Resumable chunked uploads for the `/api/uploads` protocol
 * (architecture section 8):
 *
 *   POST   /api/uploads               {filename, size, mime?, last_modified?, library_id?, expected_user_id?} -> {id, chunk_size, received}
 *   PUT    /api/uploads/:id?offset=N  raw bytes (<= 64 MiB)                     -> {received}  (409 {received} on mismatch)
 *   GET    /api/uploads/:id                                                    -> {id, filename, size, received, state}
 *   POST   /api/uploads/:id/verify                                             -> {matches}
 *   POST   /api/uploads/:id/complete                                           -> Download
 *   DELETE /api/uploads/:id                                                    -> 204, 409 if complete, 503 while publishing
 *
 * Chunks are 16 MiB (the server's `chunk_size`). After a dropped connection
 * or an offset mismatch the uploader asks the server how much it holds and
 * continues from there. Chunks go over XHR so progress is reported within a
 * chunk, not only between chunks.
 */
import {
  ApiError,
  FALLBACK_MESSAGES,
  STATUS_CODES,
  isErrorEnvelope,
  notifyUnauthorized,
  uploads,
} from './client';
import type {Download, UploadCreated, UploadStatus} from './types';

export const UPLOAD_CHUNK_SIZE = 16 * 1024 * 1024;
const MAX_CHUNK_SIZE = 64 * 1024 * 1024;
const DEFAULT_RETRIES = 6;

export type UploadPhase = 'starting' | 'uploading' | 'finishing' | 'done' | 'paused' | 'cancelled' | 'failed';

export interface UploadProgress {
  uploadId: string | null;
  phase: UploadPhase;
  /** Bytes the server has acknowledged plus bytes in flight. */
  loaded: number;
  total: number;
  /** 0..1 */
  fraction: number;
  /** Smoothed transfer rate. */
  bytesPerSecond: number;
}

export interface UploadOptions {
  /** Bind new and replacement sessions to the person who queued the file. */
  expectedUserId?: string;
  libraryId?: string;
  /** Avoid deferred requests after the queue changes hands. */
  isCurrent?: () => boolean;
  /** Resume an upload created earlier (for example after a reload). */
  resumeId?: string;
  /** A manually selected replacement handle needs proof beyond file metadata. */
  reselected?: boolean;
  onProgress?: (progress: UploadProgress) => void;
  onVerify?: (verified: number, received: number) => void;
  /** Called once the server has assigned an id, so callers can persist it for resuming. */
  onCreated?: (uploadId: string) => void;
  /** Attempts per chunk before giving up. */
  retries?: number;
}

function abortedError(): ApiError {
  return new ApiError('aborted', FALLBACK_MESSAGES.aborted ?? '', 0);
}

/** A signal aborted before a listener is attached never fires 'abort', so check first. */
function throwIfAborted(signal: AbortSignal): void {
  if (signal.aborted) throw abortedError();
}

function sleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(abortedError());
      return;
    }
    const timer = setTimeout(resolve, ms);
    signal.addEventListener(
      'abort',
      () => {
        clearTimeout(timer);
        reject(new ApiError('aborted', FALLBACK_MESSAGES.aborted ?? '', 0));
      },
      {once: true},
    );
  });
}

/** PUT one chunk with XHR so the browser reports byte progress. */
function putChunk(
  uploadId: string,
  offset: number,
  chunk: Blob,
  signal: AbortSignal,
  onBytes: (sent: number) => void,
): Promise<number> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(abortedError());
      return;
    }
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', `/api/uploads/${encodeURIComponent(uploadId)}?offset=${offset}`);
    xhr.withCredentials = true;
    xhr.responseType = 'text';
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.setRequestHeader('Accept', 'application/json');

    const onAbort = () => xhr.abort();
    signal.addEventListener('abort', onAbort, {once: true});
    const cleanup = () => signal.removeEventListener('abort', onAbort);

    xhr.upload.onprogress = event => onBytes(event.loaded);
    xhr.onabort = () => {
      cleanup();
      reject(new ApiError('aborted', FALLBACK_MESSAGES.aborted ?? '', 0));
    };
    xhr.onerror = () => {
      cleanup();
      reject(new ApiError('network', FALLBACK_MESSAGES.network ?? '', 0));
    };
    xhr.onload = () => {
      cleanup();
      let body: unknown;
      try {
        body = xhr.responseText ? (JSON.parse(xhr.responseText) as unknown) : undefined;
      } catch {
        body = undefined;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        const received = (body as {received?: unknown} | undefined)?.received;
        if (received !== offset + chunk.size) {
          reject(new ApiError('network', 'The server did not confirm that part of the upload.', 0));
          return;
        }
        resolve(received);
        return;
      }
      const code = isErrorEnvelope(body)
        ? body.error.code
        : (STATUS_CODES[xhr.status] ?? (xhr.status >= 500 ? 'internal' : 'unknown'));
      const message = isErrorEnvelope(body)
        ? body.error.message
        : (FALLBACK_MESSAGES[code] ?? FALLBACK_MESSAGES.unknown ?? '');
      const error = new ApiError(code, message, xhr.status, body);
      if (xhr.status === 401) notifyUnauthorized(error);
      reject(error);
    };
    xhr.send(chunk);
  });
}

/** A stalled PUT carries a byte hint on a 400. Read the authoritative status before retrying. */
function stalledChunk(error: unknown, offset: number, end: number): boolean {
  if (!(error instanceof ApiError) || error.status !== 400 || error.code !== 'bad_request'
    || !isErrorEnvelope(error.body) || error.body.error.field != null) return false;
  const count = (error.body as {received?: unknown}).received;
  return typeof count === 'number' && Number.isSafeInteger(count) && count >= offset && count <= end;
}

export class DifferentUploadFile extends Error {
  constructor() {
    super('The contents differ. Choose the original file or discard this partial upload.');
  }
}

/** The server has all the bytes, but has not released the verified file for sorting. */
export const PUBLICATION_NOTE = 'The server will retry. Check available storage and write access if this continues.';

export class PendingPublication extends Error {
  constructor(message?: string) {
    super(message || PUBLICATION_NOTE);
  }
}

/** Compare bytes acknowledged outside this runner before appending or finishing.
 * Keep just one chunk in memory, even for a multi-gigabyte video. */
async function verifyPartial(
  file: File, id: string, offset: number, received: number, signal: AbortSignal, progress?: UploadOptions['onVerify'],
) {
  while (offset < received) {
    throwIfAborted(signal);
    progress?.(offset, received);
    const end = Math.min(offset + UPLOAD_CHUNK_SIZE, received);
    const bytes = await file.slice(offset, end).arrayBuffer();
    const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes));
    const sha256 = Array.from(hash, b => b.toString(16).padStart(2, '0')).join('');
    throwIfAborted(signal);
    const result = await uploads.verify(id, {offset, received, sha256}, signal).catch(error => {
      if (error instanceof ApiError && (error.status === 404 || error.status === 405)) {
        throw new ApiError('conflict', 'Can’t verify this partial upload. Check Downloads and the server version before trying again.', 409);
      }
      throw error;
    });
    throwIfAborted(signal);
    if (result?.matches === false) throw new DifferentUploadFile();
    if (result?.matches !== true) throw new ApiError('conflict', 'The partial upload could not be verified.', 409);
    offset = end;
  }
}

function isRetryable(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true;
  if (error.code === 'aborted') return false;
  return error.code === 'network' || error.status >= 500 || error.status === 429 || error.status === 409;
}

/** Only a missing or expired session allows a fresh upload. Cancellation is terminal. */
export async function uploadStatus(id: string, size: number, signal?: AbortSignal): Promise<UploadStatus | null> {
  let status: UploadStatus;
  try {
    status = await uploads.status(id, signal);
  } catch (error) {
    if (error instanceof ApiError && (error.status === 404 || error.status === 410)) return null;
    throw error;
  }
  if (status?.id === id && status.size === size) {
    if ((status.state === 'complete' || status.state === 'publishing') && status.received === size) return status;
    if (status.state === 'cancelled') return status;
    if (status.state === 'receiving' && Number.isSafeInteger(status.received)
      && status.received >= 0 && status.received <= size) return status;
  }
  throw new ApiError('conflict', 'Could not verify this upload. Check Downloads before trying again.', 409);
}

/** A recovered completion has no Download object. Only POST /complete returns one. */
export class ResumableUpload {
  readonly file: File;
  private readonly options: UploadOptions;
  private controller = new AbortController();
  private uploadId: string | null;
  private creating?: Promise<UploadCreated>;
  private chunkSize = UPLOAD_CHUNK_SIZE;
  private acknowledged = 0;
  // Displayed progress after a pause may include still-unverified bytes.
  private verifiedThrough = 0;
  private finishingAttempted = false;
  private phase: UploadPhase = 'starting';
  private isCancelled = false;
  private rate = 0;
  private lastSample: {time: number; bytes: number} | null = null;

  constructor(file: File, options: UploadOptions = {}) {
    this.file = file;
    this.options = options;
    this.uploadId = options.resumeId ?? null;
  }

  get id(): string | null {
    return this.uploadId;
  }

  private emit(inFlight = 0) {
    const loaded = Math.min(this.file.size, this.acknowledged + inFlight);
    const now = performance.now();
    if (this.lastSample) {
      const dt = (now - this.lastSample.time) / 1000;
      if (dt >= 0.25) {
        const instant = Math.max(0, loaded - this.lastSample.bytes) / dt;
        this.rate = this.rate === 0 ? instant : this.rate * 0.7 + instant * 0.3;
        this.lastSample = {time: now, bytes: loaded};
      }
    } else {
      this.lastSample = {time: now, bytes: loaded};
    }
    this.options.onProgress?.({
      uploadId: this.uploadId,
      phase: this.phase,
      loaded,
      total: this.file.size,
      fraction: this.file.size === 0 ? 1 : loaded / this.file.size,
      bytesPerSecond: this.rate,
    });
  }

  private async checkSession(id: string, signal: AbortSignal) {
    const status = await uploadStatus(id, this.file.size, signal);
    throwIfAborted(signal);
    if (status?.state === 'publishing') throw new PendingPublication(status.error);
    if (status?.state === 'cancelled') {
      this.isCancelled = true;
      throw abortedError();
    }
    return status;
  }

  // A different tab can resume this session while this runner is paused or
  // recovering from a stalled PUT. An offset alone is never proof of the data.
  private async acceptOffset(id: string, received: number, signal: AbortSignal) {
    await verifyPartial(this.file, id, this.verifiedThrough, received, signal, this.options.onVerify);
    this.verifiedThrough = received;
    this.acknowledged = received;
  }

  private async ensureSession(signal: AbortSignal): Promise<'receiving' | 'complete'> {
    if (this.uploadId) {
      const status = await this.checkSession(this.uploadId, signal);
      if (status?.state === 'complete') return 'complete';
      if (status) {
        await this.acceptOffset(this.uploadId, status.received, signal);
        return 'receiving';
      }
      if (this.finishingAttempted || this.options.reselected || this.verifiedThrough > 0) {
        throw new ApiError('conflict', 'Upload receipt missing. Check Downloads before uploading again.', 409);
      }
    }
    this.creating = uploads.create(
      {
        expected_user_id: this.options.expectedUserId,
        library_id: this.options.libraryId,
        filename: this.file.name,
        size: this.file.size,
        mime: this.file.type || undefined,
        last_modified: this.file.lastModified ? Math.floor(this.file.lastModified / 1000) : undefined,
      },
      signal,
    );
    try {
      const created = await this.creating;
      if (typeof created?.id !== 'string' || !created.id.trim() || created.received !== 0
        || !Number.isSafeInteger(created.chunk_size) || created.chunk_size < 1) {
        throw new ApiError('conflict', 'The server did not confirm a new upload.', 409);
      }
      this.uploadId = created.id;
      this.verifiedThrough = 0;
      this.chunkSize = Math.min(MAX_CHUNK_SIZE, created.chunk_size);
      this.acknowledged = created.received;
      this.options.onCreated?.(created.id);
      return 'receiving';
    } finally {
      this.creating = undefined;
    }
  }

  private finished(download: Download | null): Download | null {
    this.acknowledged = this.file.size;
    this.phase = 'done';
    this.emit();
    return download;
  }

  async start(): Promise<Download | null> {
    if (this.isCancelled) throw new ApiError('aborted', FALLBACK_MESSAGES.aborted ?? '', 0);
    if (this.controller.signal.aborted) this.controller = new AbortController();
    const signal = this.controller.signal;
    const retries = this.options.retries ?? DEFAULT_RETRIES;
    // A resume starts a fresh speed measurement; bytes the server already had are not speed.
    this.rate = 0;
    this.lastSample = null;
    this.phase = 'starting';
    this.emit();

    try {
      const state = await this.ensureSession(signal);
      throwIfAborted(signal);
      if (this.isCancelled) throw abortedError();
      if (state === 'complete') return this.finished(null);
      const uploadId = this.uploadId;
      if (!uploadId) throw new ApiError('unknown', FALLBACK_MESSAGES.unknown ?? '', 0);

      this.phase = 'uploading';
      this.emit();
      let failures = 0;
      this.lastSample = null;
      while (this.acknowledged < this.file.size) {
        throwIfAborted(signal);
        const offset = this.acknowledged;
        const chunk = this.file.slice(offset, Math.min(this.file.size, offset + this.chunkSize));
        try {
          this.acknowledged = await putChunk(uploadId, offset, chunk, signal, sent => this.emit(sent));
          this.verifiedThrough = this.acknowledged;
          failures = 0;
          this.emit();
        } catch (error) {
          // A cancelled session can return the same 409 body as an offset
          // mismatch. Only a verified session can authorize more bytes.
          const conflict = error instanceof ApiError && error.status === 409;
          const stalled = stalledChunk(error, offset, offset + chunk.size);
          if ((!stalled && !isRetryable(error)) || failures >= retries) throw error;
          failures += 1;
          if (!conflict && !stalled) await sleep(Math.min(30_000, 1000 * 2 ** failures), signal);
          let status: UploadStatus | null;
          try {
            status = await this.checkSession(uploadId, signal);
          } catch (checkError) {
            // A temporary outage still gets the remaining chunk retries on this same id.
            if (!conflict && !stalled && checkError instanceof ApiError && checkError.status !== 409 && isRetryable(checkError)) continue;
            throw checkError;
          }
          if (!status) throw error;
          if (status.state === 'complete') return this.finished(null);
          if (conflict && status.received === offset) throw error;
          if (stalled && status.received <= offset) await sleep(Math.min(30_000, 1000 * 2 ** failures), signal);
          await this.acceptOffset(uploadId, status.received, signal);
          this.emit();
        }
      }

      throwIfAborted(signal);
      this.phase = 'finishing';
      this.emit();
      let download: Download;
      try {
        this.finishingAttempted = true;
        download = await uploads.complete(uploadId);
        // Older servers used a different download ID. Only the original receipt can confirm that case.
        if (download?.id !== uploadId || download.kind !== 'upload'
          || !['completed', 'sorting', 'sorted'].includes(download.state)
          || download.done_bytes !== this.file.size || download.total_bytes !== this.file.size) {
          throw new ApiError('network', 'The server did not confirm the upload. Check Downloads before trying again.', 0);
        }
      } catch (error) {
        // A lost reply may have followed a successful commit. Never replay the write here.
        if (signal.aborted || !isRetryable(error)) throw error;
        const status = await this.checkSession(uploadId, signal);
        if (status?.state !== 'complete') throw error;
        return this.finished(null);
      }
      return this.finished(download);
    } catch (error) {
      if (error instanceof ApiError && error.code === 'aborted') {
        this.phase = this.isCancelled ? 'cancelled' : 'paused';
        if (!this.isCancelled && await this.refreshReceived()) return this.finished(null);
      } else {
        this.phase = 'failed';
      }
      this.emit();
      throw error;
    }
  }

  /**
   * After a pause: the server keeps the part of the interrupted chunk that
   * arrived, so show its count rather than the last whole chunk (a paused
   * upload would otherwise drop back to 0%). It records that part once the
   * aborted request ends, so ask twice, a moment apart.
   */
  private async refreshReceived(): Promise<boolean> {
    const uploadId = this.uploadId;
    if (!uploadId) return false;
    for (const delay of [150, 500]) {
      await new Promise(resolve => setTimeout(resolve, delay));
      if (this.isCancelled || this.options.isCurrent?.() === false) return false;
      try {
        const status = await uploadStatus(uploadId, this.file.size);
        if (status?.state === 'complete') return true;
        if (status?.state === 'cancelled') {
          this.isCancelled = true;
          this.phase = 'cancelled';
          return false;
        }
        if (!status || status.received <= this.acknowledged) continue;
        this.acknowledged = status.received;
        return false;
      } catch {
        return false;
      }
    }
    return false;
  }

  /** Stops sending. The partial upload stays on the server; call `start()` to continue. */
  pause(): void {
    this.phase = 'paused';
    this.controller.abort();
  }

  /** Stop before sending any more bytes, even if POST /uploads is still assigning an id. */
  async cancel(): Promise<CancelResult> {
    this.isCancelled = true;
    this.phase = 'cancelled';
    if (this.creating) {
      try {
        await this.creating;
      } catch {
        return 'unconfirmed';
      }
    }
    this.controller.abort();
    if (!this.uploadId) return 'stopped';
    return cancelSession(this.uploadId, this.file.size, this.options.isCurrent);
  }
}

export type CancelResult = 'stopped' | 'complete' | 'publishing' | 'unconfirmed';

export async function cancelSession(id: string, size: number, isCurrent = () => true): Promise<CancelResult> {
  if (!isCurrent()) return 'unconfirmed';
  try {
    await uploads.cancel(id);
  } catch (error) {
    if (error instanceof ApiError && error.code === 'upload_publishing') return 'publishing';
    return error instanceof ApiError && error.status === 409 ? 'complete' : 'unconfirmed';
  }
  // Older servers also return 204 when completion beat cancellation.
  if (!isCurrent()) return 'unconfirmed';
  try {
    const status = await uploadStatus(id, size);
    if (!status || status.state === 'cancelled') return 'stopped';
    if (status.state === 'publishing') return 'publishing';
    return status.state === 'complete' ? 'complete' : 'unconfirmed';
  } catch {
    return 'unconfirmed';
  }
}

/** Uploads one file to completion. Abort with `signal` to pause (the server keeps the partial file). */
export function uploadFile(
  file: File,
  options: UploadOptions & {signal?: AbortSignal} = {},
): Promise<Download | null> {
  const upload = new ResumableUpload(file, options);
  options.signal?.addEventListener('abort', () => upload.pause(), {once: true});
  return upload.start();
}
