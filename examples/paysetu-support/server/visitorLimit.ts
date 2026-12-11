/**
 * A per-visitor limit for the public chatbot. Every visitor shares one Prahari key, and the
 * gateway sees only Vercel's addresses, so without this one script could use up the key's
 * rate limit and daily budget for everyone.
 *
 * Counts live in the function instance's memory. Vercel reuses warm instances, so this stops a
 * single busy client; it is not a global guarantee across instances. The key's small daily
 * budget in Prahari stays the hard cap.
 */
export interface Window {
  limit: number
  ms: number
}

export const VISITOR_WINDOWS: readonly Window[] = [
  { limit: 8, ms: 60_000 }, // a burst a person can type
  { limit: 60, ms: 24 * 60 * 60_000 }, // a fair share of a demo day
]

const MAX_TRACKED = 10_000

export class VisitorLimiter {
  private readonly hits = new Map<string, number[]>()
  private readonly windows: readonly Window[]
  private readonly now: () => number

  constructor(windows: readonly Window[] = VISITOR_WINDOWS, now: () => number = Date.now) {
    this.windows = windows
    this.now = now
  }

  /** Records one message and returns 0 if allowed, or the seconds until the visitor may try again. */
  take(visitor: string): number {
    const now = this.now()
    const longest = Math.max(...this.windows.map((w) => w.ms))
    const recent = (this.hits.get(visitor) ?? []).filter((t) => now - t < longest)
    for (const w of this.windows) {
      const inWindow = recent.filter((t) => now - t < w.ms)
      if (inWindow.length >= w.limit) {
        this.hits.set(visitor, recent)
        return Math.max(1, Math.ceil((inWindow[0]! + w.ms - now) / 1000))
      }
    }
    recent.push(now)
    if (!this.hits.has(visitor) && this.hits.size >= MAX_TRACKED) {
      // Forget the oldest visitor rather than grow without bound.
      const oldest = this.hits.keys().next().value
      if (oldest !== undefined) this.hits.delete(oldest)
    }
    this.hits.delete(visitor) // re-insert so iteration order tracks recent activity
    this.hits.set(visitor, recent)
    return 0
  }
}

/** The visitor's address as Vercel reports it. Vercel sets these headers itself; clients cannot spoof them. */
export function visitorKey(headers: Headers): string {
  return headers.get('x-real-ip') ?? headers.get('x-forwarded-for')?.split(',')[0]?.trim() ?? 'unknown'
}
