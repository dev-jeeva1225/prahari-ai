// @vitest-environment node
import { VisitorLimiter, visitorKey } from '../../server/visitorLimit.ts'
import { MAX_CONTEXT_CHARS, recentHistory } from '../../shared/history.ts'

describe('VisitorLimiter', () => {
  it('allows a burst, then asks the visitor to wait, without affecting others', () => {
    let now = 0
    const limiter = new VisitorLimiter([{ limit: 3, ms: 60_000 }], () => now)
    expect([limiter.take('a'), limiter.take('a'), limiter.take('a')]).toEqual([0, 0, 0])
    expect(limiter.take('a')).toBe(60)
    expect(limiter.take('b')).toBe(0)
    now = 60_000
    expect(limiter.take('a')).toBe(0)
  })

  it('applies the longer window too', () => {
    let now = 0
    const limiter = new VisitorLimiter([{ limit: 10, ms: 60_000 }, { limit: 2, ms: 3_600_000 }], () => now)
    limiter.take('a')
    now = 120_000
    limiter.take('a')
    now = 240_000
    expect(limiter.take('a')).toBe(3_600 - 240)
  })

  it('reads the address Vercel reports', () => {
    expect(visitorKey(new Headers({ 'x-real-ip': '203.0.113.7' }))).toBe('203.0.113.7')
    expect(visitorKey(new Headers({ 'x-forwarded-for': '203.0.113.8, 10.0.0.1' }))).toBe('203.0.113.8')
    expect(visitorKey(new Headers())).toBe('unknown')
  })
})

describe('recentHistory', () => {
  it('caps the characters sent, keeping the latest question', () => {
    const big = 'x'.repeat(5_000)
    const messages = [
      { role: 'user' as const, content: big },
      { role: 'assistant' as const, content: big },
      { role: 'user' as const, content: big },
      { role: 'assistant' as const, content: 'short' },
      { role: 'user' as const, content: 'latest' },
    ]
    const kept = recentHistory(messages)
    expect(kept.reduce((n, m) => n + m.content.length, 0)).toBeLessThanOrEqual(MAX_CONTEXT_CHARS)
    expect(kept[0]!.role).toBe('user')
    expect(kept.at(-1)!.content).toBe('latest')
  })
})
