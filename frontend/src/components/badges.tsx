import { Fragment } from 'react'
import { Badge, type BadgeTone } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'
import type { Attempt, CacheOutcome } from '@/lib/schemas'
import { attemptLabel, attemptTone } from './attempts'

const cacheLabels: Record<CacheOutcome, { label: string; tone: BadgeTone }> = {
  exact: { label: 'Cache: exact', tone: 'green' },
  semantic: { label: 'Cache: semantic', tone: 'green' },
  miss: { label: 'Cache: miss', tone: 'neutral' },
  guard_blocked: { label: 'Guard refused', tone: 'amber' },
  bypass: { label: 'No cache', tone: 'neutral' },
}

export function CacheBadge({ outcome }: { outcome: CacheOutcome }) {
  const { label, tone } = cacheLabels[outcome]
  return (
    <Badge tone={tone} dot>
      {label}
    </Badge>
  )
}

export function StatusBadge({ status, httpStatus }: { status: string; httpStatus: number }) {
  return (
    <Badge tone={status === 'success' ? 'green' : 'red'} dot className="font-mono">
      {httpStatus}
    </Badge>
  )
}

export function AttemptBadge({ attempt }: { attempt: Attempt }) {
  return (
    <Badge tone={attemptTone(attempt)} dot title={attempt.reason ?? undefined}>
      {attemptLabel(attempt)}
    </Badge>
  )
}

export function RedactionBadges({ counts }: { counts: Record<string, number> }) {
  const entries = Object.entries(counts)
  if (entries.length === 0) return <span className="text-zinc-400">—</span>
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

const PLACEHOLDER = /(\[[A-Z]+_\d+\])/g

/**
 * Text with PII placeholders such as [AADHAAR_1] shown as brand-tinted chips, so it is obvious
 * what the provider saw instead of the real value. The plain text stays in the accessible name.
 */
export function RedactedText({ text, className }: { text: string; className?: string }) {
  const parts = text.split(PLACEHOLDER)
  return (
    <span className={cn('whitespace-pre-wrap break-words', className)} aria-label={text}>
      {parts.map((part, i) =>
        i % 2 === 1 ? (
          <mark
            key={i}
            className="mx-0.5 rounded bg-brand-100 px-1 py-px font-mono text-[0.85em] font-medium text-brand-800 ring-1 ring-inset ring-brand-500/25 dark:bg-brand-500/15 dark:text-brand-300"
          >
            {part}
          </mark>
        ) : (
          <Fragment key={i}>{part}</Fragment>
        ),
      )}
    </span>
  )
}
