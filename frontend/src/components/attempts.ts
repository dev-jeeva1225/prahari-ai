import type { BadgeTone } from '@/components/ui/primitives'
import type { Attempt } from '@/lib/schemas'

const attemptTones: Record<Attempt['outcome'], BadgeTone> = {
  success: 'green',
  failed: 'red',
  skipped: 'amber',
  rejected: 'red',
}

export function attemptLabel(attempt: Attempt) {
  return `${attempt.provider} · ${attempt.outcome}${
    attempt.outcome === 'skipped' ? ' (circuit open)' : attempt.outcome === 'failed' ? ` (${attempt.status})` : ''
  }`
}

export function attemptTone(attempt: Attempt): BadgeTone {
  return attemptTones[attempt.outcome]
}
