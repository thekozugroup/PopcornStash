/** Only explicit input advances a browser session; fetches and media never do. */
export const BROWSER_IDLE_MS = 15 * 60 * 1000;
export const ACTIVITY_INTERVAL_MS = 10_000;
export const IDLE_WARNING_MS = 60_000;

export interface IdleDeadline {server_time: number; idle_expires_at: number}

export class BrowserIdle {
  private deadline: number;
  private serverExpiry: number;
  private lastSent = -Infinity;
  private expired = false;
  constructor(now: number, initial?: IdleDeadline) {
    this.serverExpiry = initial?.idle_expires_at ?? 0;
    this.deadline = initial ? now + Math.max(0, initial.idle_expires_at - initial.server_time) * 1000 : now + BROWSER_IDLE_MS;
  }
  remaining(now: number): number { return Math.max(0, this.deadline - now); }
  nextCheck(now: number): number {
    const left = this.remaining(now);
    return Math.min(30_000, left > IDLE_WARNING_MS ? left - IDLE_WARNING_MS : left);
  }
  check(now: number, serverTime?: number): boolean {
    if (now >= this.deadline || (serverTime != null && this.serverExpiry > 0 && serverTime >= this.serverExpiry)) {
      this.expired = true;
    }
    return this.expired;
  }
  input(now: number): boolean {
    if (this.check(now) || now - this.lastSent < ACTIVITY_INTERVAL_MS) return false;
    this.lastSent = now;
    return true;
  }
  acknowledge(now: number, next: IdleDeadline): void {
    // A delayed response must never reopen a screen that has already locked.
    // Re-reading the same lease (focus, another tab) must not buy extra time.
    if (this.check(now) || next.idle_expires_at < this.serverExpiry) return;
    const deadline = now + Math.max(0, next.idle_expires_at - next.server_time) * 1000;
    this.deadline = next.idle_expires_at === this.serverExpiry
      ? Math.min(this.deadline, deadline)
      : deadline;
    this.serverExpiry = next.idle_expires_at;
  }
}
