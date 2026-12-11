import { describe, expect, it } from 'vitest'
import { describeStep, differingWords, placeholderValues, resultStats, revealDelay } from '../story'
import { cacheTrace, outageTrace, piiTrace } from './fixtures'

describe('describeStep', () => {
  it('names each cache outcome in plain words', () => {
    expect(cacheTrace.steps.map((s) => describeStep(s).headline)).toEqual([
      'Sent to the AI provider',
      'Answered from the cache: identical question',
      'Answered from the cache: same meaning (99% similar)',
      'Sent to the AI provider',
      'Cache refused: ₹500 ≠ ₹5000',
    ])
  })

  it('tells failover, the circuit opening and the skipped provider apart', () => {
    const headlines = outageTrace.steps.map((s) => describeStep(s).headline)
    expect(headlines[0]).toBe('Primary provider down: backup answered')
    expect(headlines[4]).toMatch(/circuit breaker opens/)
    expect(headlines[5]).toBe('Circuit open: primary skipped, backup answered')
  })
})

describe('differingWords', () => {
  it('finds the one detail that changed', () => {
    expect(differingWords('Please transfer ₹500 to Ravi today', 'Please transfer ₹5000 to Ravi today')).toMatchObject({ before: '₹500', after: '₹5000' })
  })

  it('returns null when the sentences share nothing', () => {
    expect(differingWords('hello there', 'goodbye now')).toBeNull()
  })
})

describe('placeholderValues', () => {
  it('pairs every placeholder with the value it replaced, including one at the end', () => {
    const s = piiTrace.steps[0]!
    expect(placeholderValues(s.providerSaw!, s.prompt)).toEqual([
      { placeholder: '[AADHAAR_1]', value: '2345 6789 0124' },
      { placeholder: '[PAN_1]', value: 'ABCPE1234F' },
      { placeholder: '[PHONE_1]', value: '+91 98765 43210' },
      { placeholder: '[UPI_1]', value: 'ravi.kumar@okaxis' },
    ])
  })

  it('stops instead of guessing when the texts do not line up', () => {
    expect(placeholderValues('Hi [NAME_1]', 'Hello Ravi')).toEqual([])
  })
})

describe('revealDelay', () => {
  it('follows the measured latency within readable bounds', () => {
    expect(revealDelay(cacheTrace.steps[1])).toBe(600)
    expect(revealDelay({ ...cacheTrace.steps[0]!, latencyMs: 5000 })).toBe(1500)
  })
})

describe('resultStats', () => {
  const money = (v: number) => `₹${v.toFixed(3)}`
  const time = (v: number) => `${Math.round(v)} ms`

  it('sums what the cache run proved', () => {
    const stats = resultStats(cacheTrace, money, time)
    expect(stats.map((s) => s.value)).toEqual(['2 of 5', '10 ms vs 700 ms', '1'])
    expect(stats[0]!.hint).toBe('Saved ₹0.020 at list price')
  })

  it('counts failovers and skipped calls', () => {
    expect(resultStats(outageTrace, money, time).map((s) => s.value)).toEqual(['6 of 6', '6', '1'])
  })

  it('counts masked values', () => {
    expect(resultStats(piiTrace, money, time).map((s) => s.value)).toEqual(['4', '0', '4'])
  })
})
