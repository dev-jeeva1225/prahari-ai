import { Badge, type BadgeTone } from '@/components/ui/primitives'
import type { Attempt, CacheOutcome } from '@/lib/schemas'

const cacheLabels: Record<CacheOutcome, { label: string; tone: BadgeTone }> = {
  exact: { label: 'Cache: exact', tone: 'green' },
  semantic: { label: 'Cache: semantic', tone: 'green' },
  miss: { label: 'Cache: miss', tone: 'neutral' },
  guard_blocked: { label: 'Guard refused', tone: 'amber' },
  bypass: { label: 'No cache', tone: 'neutral' },
}

export function CacheBadge({ outcome }: { outcome: CacheOutcome }) {
  const { label, tone } = cacheLabels[outcome]
  return <Badge tone={tone}>{label}</Badge>
}

export function StatusBadge({ status, httpStatus }: { status: string; httpStatus: number }) {
  return status === 'success' ? <Badge tone="green">{httpStatus}</Badge> : <Badge tone="red">{httpStatus}</Badge>
}

const attemptTones: Record<Attempt['outcome'], BadgeTone> = {
  success: 'green',
  failed: 'red',
  skipped: 'amber',
  rejected: 'red',
}

export function AttemptBadge({ attempt }: { attempt: Attempt }) {
  return (
    <Badge tone={attemptTones[attempt.outcome]} title={attempt.reason ?? undefined}>
      {attempt.provider} · {attempt.outcome}
      {attempt.outcome === 'skipped' ? ' (circuit open)' : attempt.outcome === 'failed' ? ` (${attempt.status})` : ''}
    </Badge>
  )
}

export function RedactionBadges({ counts }: { counts: Record<string, number> }) {
  const entries = Object.entries(counts)
  if (entries.length === 0) return <span className="text-slate-400">—</span>
  return (
    <span className="flex flex-wrap gap-1">
      {entries.map(([type, n]) => (
        <Badge key={type} tone="violet">
          {type} ×{n}
        </Badge>
      ))}
    </span>
  )
}
