import type { DemoStep, DemoTrace } from '@/lib/schemas'

/**
 * Plain-language story for the live demo: what each scenario will do (the plan), how to read each
 * measured step, and what the run proved. Pure functions, so the wording is unit-tested.
 */

export type Scenario = 'cache' | 'pii' | 'outage'

export interface PlanStep {
  /** What the scenario does at this step. */
  action: string
  /** What to look for in the result. */
  expect: string
}

export const PLANS: Record<Scenario, PlanStep[]> = {
  cache: [
    { action: 'Ask a question', expect: 'Nothing is cached yet, so it goes to the AI provider. The answer is saved.' },
    { action: 'Ask the exact same question', expect: 'Answered from the cache in milliseconds, at no cost.' },
    { action: 'Ask it in different words', expect: 'Different wording, same meaning: answered from the cache.' },
    { action: 'Ask to transfer ₹500', expect: 'A new question, so it goes to the provider.' },
    {
      action: 'Ask to transfer ₹5000',
      expect: 'Almost the same sentence, but a different amount. A plain cache would reuse the ₹500 answer. Prahari refuses.',
    },
  ],
  pii: [
    { action: 'The customer sends personal details', expect: 'Aadhaar, PAN, phone number and UPI ID in one message.' },
    { action: 'Prahari masks them', expect: 'Each value becomes a placeholder before anything leaves the gateway.' },
    { action: 'The AI answers', expect: 'It only ever sees and repeats the placeholders.' },
    { action: 'Prahari restores them', expect: 'The customer gets an answer with their real values back.' },
  ],
  outage: [
    { action: 'Request 1', expect: 'The primary provider is down. The backup answers.' },
    { action: 'Request 2', expect: 'Primary fails again. The backup answers.' },
    { action: 'Request 3', expect: 'Primary fails again. The backup answers.' },
    { action: 'Request 4', expect: 'Primary fails again. The backup answers.' },
    { action: 'Request 5', expect: 'The 5th failure in a row opens the circuit breaker.' },
    { action: 'Request 6', expect: 'The circuit is open: the broken provider is skipped, no wasted call.' },
  ],
}

export const SCENARIO_TITLES: Record<Scenario, string> = {
  cache: 'Cache that knows ₹500 from ₹5000',
  pii: 'Personal data never leaves',
  outage: 'Survive a provider outage',
}

export type Tone = 'cache' | 'provider' | 'guard' | 'fallback' | 'skip'

export interface StepStory {
  headline: string
  tone: Tone
}

const PRIMARY = 'simulated-primary'

export function primaryFailed(step: DemoStep): boolean {
  return step.attempts.some((a) => a.provider === PRIMARY && a.outcome === 'failed')
}

export function primarySkipped(step: DemoStep): boolean {
  return step.attempts.some((a) => a.provider === PRIMARY && a.outcome === 'skipped')
}

/** One line that says what happened to this request, in words a visitor understands. */
export function describeStep(step: DemoStep): StepStory {
  switch (step.cacheOutcome) {
    case 'exact':
      return { headline: 'Answered from the cache: identical question', tone: 'cache' }
    case 'semantic':
      return {
        headline: `Answered from the cache: same meaning (${Math.round((step.similarity ?? 0) * 100)}% similar)`,
        tone: 'cache',
      }
    case 'guard_blocked': {
      const diff = differingWords(step.comparedWith ?? '', step.prompt)
      const what = diff ? `${diff.before} ≠ ${diff.after}` : 'the details differ'
      return { headline: `Cache refused: ${what}`, tone: 'guard' }
    }
  }
  if (primarySkipped(step)) return { headline: 'Circuit open: primary skipped, backup answered', tone: 'skip' }
  if (primaryFailed(step) && step.note?.includes('Circuit: OPEN')) {
    return { headline: 'Another failure: the circuit breaker opens. Backup answered', tone: 'fallback' }
  }
  if (primaryFailed(step)) return { headline: 'Primary provider down: backup answered', tone: 'fallback' }
  return { headline: 'Sent to the AI provider', tone: 'provider' }
}

/**
 * The words that differ between two otherwise similar sentences, for example ₹500 vs ₹5000.
 * Returns null when the sentences share no common start or end (nothing useful to highlight).
 */
export function differingWords(before: string, after: string): { before: string; after: string; prefix: string; suffix: string } | null {
  const a = before.split(/(\s+)/)
  const b = after.split(/(\s+)/)
  let start = 0
  while (start < a.length && start < b.length && a[start] === b[start]) start++
  let endA = a.length
  let endB = b.length
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) {
    endA--
    endB--
  }
  if (start === 0 && endA === a.length) return null
  const changedBefore = a.slice(start, endA).join('').trim()
  const changedAfter = b.slice(start, endB).join('').trim()
  if (!changedBefore || !changedAfter) return null
  return { before: changedBefore, after: changedAfter, prefix: b.slice(0, start).join(''), suffix: b.slice(endB).join('') }
}

const PLACEHOLDER = /\[[A-Z]+_\d+\]/g

/**
 * Pairs each placeholder with the real value it replaced, by aligning the masked text with the
 * original: [AADHAAR_1] → "2345 6789 0124". Values never leave the visitor's browser view; this
 * only explains the two texts the demo already returned.
 */
export function placeholderValues(masked: string, original: string): { placeholder: string; value: string }[] {
  const pairs: { placeholder: string; value: string }[] = []
  const literals = masked.split(PLACEHOLDER)
  const placeholders = masked.match(PLACEHOLDER) ?? []
  let cursor = 0
  for (let i = 0; i < placeholders.length; i++) {
    const before = literals[i]!
    const after = literals[i + 1]!
    if (original.startsWith(before, cursor)) cursor += before.length
    else return pairs
    // The value runs until the next literal text; the last value runs until the closing text.
    const last = i === placeholders.length - 1
    let end: number
    if (last) end = original.endsWith(after) ? original.length - after.length : -1
    else if (after === '') return pairs // two placeholders back to back cannot be told apart
    else end = original.indexOf(after, cursor)
    if (end <= cursor) return pairs
    pairs.push({ placeholder: placeholders[i]!, value: original.slice(cursor, end) })
    cursor = end
  }
  return pairs
}

/** How long to show "working on it" before revealing a step: the measured latency, kept readable. */
export function revealDelay(step: DemoStep | undefined): number {
  if (!step) return 700
  return Math.min(1200, Math.max(300, step.latencyMs)) + 300
}

export interface ResultStat {
  label: string
  value: string
  hint?: string
}

/** The numbers that show what the run proved. */
export function resultStats(trace: DemoTrace, money: (v: number) => string, time: (v: number) => string): ResultStat[] {
  const steps = trace.steps
  if (trace.scenario === 'pii') {
    const masked = Object.values(steps[0]?.redactions ?? {}).reduce((n, c) => n + c, 0)
    return [
      { label: 'Values masked', value: String(masked), hint: 'Before the request left Prahari' },
      { label: 'Real values sent to the AI', value: '0', hint: 'It saw placeholders only' },
      { label: 'Restored for the customer', value: String(masked), hint: 'In the answer they received' },
    ]
  }
  if (trace.scenario === 'outage') {
    const ok = steps.filter((s) => s.attempts.some((a) => a.outcome === 'success')).length
    const fallbacks = steps.filter((s) => primaryFailed(s) || primarySkipped(s)).length
    const skipped = steps.filter(primarySkipped).length
    return [
      { label: 'Requests answered', value: `${ok} of ${steps.length}`, hint: 'Although the primary was down' },
      { label: 'Answered by the backup', value: String(fallbacks), hint: 'Automatic failover' },
      { label: 'Wasted calls avoided', value: String(skipped), hint: 'Skipped by the open circuit' },
    ]
  }
  const hits = steps.filter((s) => s.cacheOutcome === 'exact' || s.cacheOutcome === 'semantic')
  const provider = steps.filter((s) => s.attempts.length > 0)
  const avg = (xs: DemoStep[]) => (xs.length ? xs.reduce((n, s) => n + s.latencyMs, 0) / xs.length : 0)
  const saved = hits.reduce((n, s) => n + Number(s.savedInr), 0)
  return [
    { label: 'Answered from the cache', value: `${hits.length} of ${steps.length}`, hint: `Saved ${money(saved)} at list price` },
    {
      label: 'Cache answer vs AI call',
      value: `${time(avg(hits))} vs ${time(avg(provider))}`,
      hint: 'Average measured latency',
    },
    {
      label: 'Unsafe reuse refused',
      value: String(steps.filter((s) => s.cacheOutcome === 'guard_blocked').length),
      hint: 'Same wording, different amount',
    },
  ]
}
