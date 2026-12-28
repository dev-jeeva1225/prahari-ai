import type { GatewayMeta } from '../shared/types.ts'

/** Plain-language labels for what Prahari did, for people who don't know the gateway. */

const PII_LABELS: Record<string, string> = {
  AADHAAR: 'Aadhaar',
  PAN: 'PAN',
  CARD: 'card number',
  UPI: 'UPI ID',
  IFSC: 'IFSC',
  PHONE: 'phone',
  EMAIL: 'email',
  ACCOUNT: 'bank account number',
  ADDRESS: 'postal address',
  CUSTOM: 'deny-listed term',
  SECRET: 'password or key',
}

export function providerLabel(provider: string | null): string {
  switch (provider) {
    case null:
      return 'no provider'
    case 'cache':
      return 'Prahari cache'
    case 'simulated-primary':
      return 'simulated AI (demo primary)'
    case 'simulated-fallback':
      return 'simulated AI (demo backup)'
    case 'gemini':
      return 'Google Gemini'
    case 'groq':
      return 'Groq'
    default:
      return provider
  }
}

export interface CacheStory {
  tone: 'hit' | 'miss' | 'guard' | 'neutral'
  title: string
  detail: string
}

export function cacheStory(meta: GatewayMeta): CacheStory {
  const sim = meta.similarity !== null ? ` (similarity ${meta.similarity.toFixed(3)})` : ''
  switch (meta.cache) {
    case 'exact':
      return {
        tone: 'hit',
        title: 'Answered from cache',
        detail: 'Someone asked exactly this before, so no AI call was made. Free and instant.',
      }
    case 'semantic':
      return {
        tone: 'hit',
        title: 'Answered from cache (same meaning)',
        detail: `A differently worded question with the same meaning was answered before${sim}. No AI call was made.`,
      }
    case 'guard_blocked':
      return {
        tone: 'guard',
        title: 'Cache refused: details differ',
        detail: `A very similar question was cached${sim}, but an amount, ID, date or other detail is different. Reusing that answer would be wrong, so Prahari asked the AI.`,
      }
    case 'miss':
      return {
        tone: 'miss',
        title: 'New question',
        detail: `Nothing similar in the cache, so Prahari sent it to ${providerLabel(meta.provider)} and saved the answer for next time.`,
      }
    case 'bypass':
      return {
        tone: 'neutral',
        title: 'Cache skipped',
        detail: 'This request is not safe to cache (for example a creative or tool-using request).',
      }
    default:
      return { tone: 'neutral', title: 'Cache not used', detail: 'Prahari did not check the cache for this request.' }
  }
}

export function piiSummary(types: Record<string, number>): string | null {
  const parts = Object.entries(types).map(([type, n]) => `${PII_LABELS[type] ?? type.toLowerCase()}${n > 1 ? ` ×${n}` : ''}`)
  return parts.length ? parts.join(', ') : null
}

export function inr(value: number | null): string {
  if (value === null) return '—'
  if (value === 0) return '₹0'
  return value < 0.01 ? `₹${value.toFixed(5)}` : `₹${value.toFixed(3)}`
}

/** Short provider name for tight spaces (pipeline chips). */
export function providerShort(provider: string | null): string {
  switch (provider) {
    case null:
      return 'none'
    case 'cache':
      return 'cache'
    case 'simulated-primary':
      return 'Simulated AI'
    case 'simulated-fallback':
      return 'Backup AI'
    case 'gemini':
      return 'Gemini'
    case 'groq':
      return 'Groq'
    default:
      return provider
  }
}

export type Tone = 'hit' | 'miss' | 'guard' | 'neutral' | 'error' | 'mask' | 'idle'

/** One-line answer to "what happened to this message?". */
export function headline(meta: GatewayMeta, error: string | null): { text: string; tone: Tone } {
  if (error) return { text: 'Not answered', tone: 'error' }
  const ai = providerLabel(meta.provider)
  switch (meta.cache) {
    case 'exact':
      return { text: 'Answered from cache: no AI call', tone: 'hit' }
    case 'semantic':
      return { text: 'Answered from cache: same meaning', tone: 'hit' }
    case 'guard_blocked':
      return { text: `Cache refused a near-match, asked ${ai}`, tone: 'guard' }
    case 'miss':
      return { text: `New question, answered by ${ai}`, tone: 'miss' }
    default:
      return { text: `Answered by ${ai}`, tone: 'neutral' }
  }
}

export interface Stage {
  key: 'mask' | 'cache' | 'ai' | 'restore'
  label: string
  status: string
  tone: Tone
}

/** The four things Prahari does to every message, in order. */
export function pipeline(meta: GatewayMeta, error: string | null): Stage[] {
  const masked = meta.redactions > 0
  const fromCache = meta.cache === 'exact' || meta.cache === 'semantic'
  const cache: Stage =
    meta.cache === 'exact' || meta.cache === 'semantic'
      ? { key: 'cache', label: 'Cache', status: meta.cache === 'exact' ? 'Hit' : 'Hit, same meaning', tone: 'hit' }
      : meta.cache === 'guard_blocked'
        ? { key: 'cache', label: 'Cache', status: 'Refused', tone: 'guard' }
        : meta.cache === 'miss'
          ? { key: 'cache', label: 'Cache', status: 'Miss', tone: 'miss' }
          : { key: 'cache', label: 'Cache', status: 'Skipped', tone: 'idle' }
  const ai: Stage = error
    ? { key: 'ai', label: 'AI', status: 'Stopped', tone: 'error' }
    : fromCache
      ? { key: 'ai', label: 'AI', status: 'Not needed', tone: 'idle' }
      : { key: 'ai', label: 'AI', status: providerShort(meta.provider), tone: meta.fallbacks > 0 ? 'guard' : 'neutral' }
  return [
    { key: 'mask', label: 'Mask', status: masked ? `${meta.redactions} masked` : 'Nothing', tone: masked ? 'mask' : 'idle' },
    cache,
    ai,
    { key: 'restore', label: 'Restore', status: masked && !error ? 'Put back' : '—', tone: masked && !error ? 'mask' : 'idle' },
  ]
}
