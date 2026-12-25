import {describe, expect, it} from 'vitest';
import {BrowserIdle, BROWSER_IDLE_MS} from './browserIdle';

describe('browser inactivity', () => {
  it('schedules the last minute exactly even after reloading between clock checks', () => {
    const idle = new BrowserIdle(0, {server_time: 1000, idle_expires_at: 1077});
    expect(idle.nextCheck(0)).toBe(17_000);
    expect(idle.nextCheck(16_999)).toBe(1);
    expect(idle.nextCheck(17_000)).toBe(30_000);
    expect(idle.nextCheck(76_999)).toBe(1);
    expect(idle.check(77_000)).toBe(true);
  });
  it('ignores delayed focus and tab replies for an unchanged or older lease', () => {
    const initial = {server_time: 1000, idle_expires_at: 1060};
    const idle = new BrowserIdle(0, initial);
    idle.acknowledge(30_000, initial);
    expect(idle.remaining(30_000)).toBe(30_000);
    idle.acknowledge(31_000, {server_time: 1031, idle_expires_at: 1931});
    idle.acknowledge(35_000, {server_time: 1030, idle_expires_at: 1930});
    expect(idle.remaining(35_000)).toBe(BROWSER_IDLE_MS - 4000);
  });
  it('locks when the server reaches expiry before the local timer', () => {
    const idle = new BrowserIdle(0, {server_time: 1000, idle_expires_at: 1060});
    expect(idle.check(59_900, 1060)).toBe(true);
    expect(idle.input(59_950)).toBe(false);
  });
  it('locks at fifteen minutes even when background checks continue', () => {
    const idle = new BrowserIdle(0);
    for (let now = 60_000; now < BROWSER_IDLE_MS; now += 60_000) expect(idle.check(now)).toBe(false);
    expect(idle.check(BROWSER_IDLE_MS)).toBe(true);
    expect(idle.input(BROWSER_IDLE_MS)).toBe(false);
  });
  it('uses the server deadline after reload and cannot revive from delayed replies', () => {
    const idle = new BrowserIdle(0, {server_time: 1000, idle_expires_at: 1005});
    expect(idle.remaining(0)).toBe(5000);
    expect(idle.check(5000)).toBe(true);
    idle.acknowledge(5001, {server_time: 1005, idle_expires_at: 1905});
    expect(idle.remaining(5001)).toBe(0);
    expect(idle.input(5002)).toBe(false);
  });
  it('throttles input reports and shares acknowledged activity without extending on checks', () => {
    const idle = new BrowserIdle(0);
    expect(idle.input(1000)).toBe(true);
    expect(idle.input(1001)).toBe(false);
    idle.acknowledge(1100, {server_time: 1, idle_expires_at: 901});
    expect(idle.remaining(1100)).toBe(BROWSER_IDLE_MS);
    expect(idle.input(11_000)).toBe(true);
  });
});
