import { ArrowRight, Check, CircleSlash, Database, Loader2, ShieldAlert, ShieldCheck, Undo2, X, Zap } from 'lucide-react'
import { Fragment, type ReactNode } from 'react'
import { Link } from 'react-router'
import { RedactedText } from '@/components/badges'
import { buttonVariants } from '@/components/ui/button-variants'
import { cn } from '@/lib/cn'
import { inr, ms } from '@/lib/format'
import type { DemoStep, DemoTrace } from '@/lib/schemas'
import {
  describeStep,
  differingWords,
  placeholderValues,
  primaryFailed,
  primarySkipped,
  resultStats,
  type PlanStep,
  type Tone,
} from './story'

export type RowState = 'planned' | 'running' | 'done'

const TONES: Record<Tone, { text: string; bubble: string; border: string }> = {
  cache: {
    text: 'text-emerald-700 dark:text-emerald-300',
    bubble: 'bg-emerald-500 text-white dark:text-zinc-950',
    border: 'border-emerald-200 dark:border-emerald-900/70',
  },
  provider: {
    text: 'text-sky-700 dark:text-sky-300',
    bubble: 'bg-sky-500 text-white dark:text-zinc-950',
    border: 'border-sky-200 dark:border-sky-900/70',
  },
  guard: {
    text: 'text-amber-700 dark:text-amber-300',
    bubble: 'bg-amber-500 text-white dark:text-zinc-950',
    border: 'border-amber-300 dark:border-amber-800/80',
  },
  fallback: {
    text: 'text-violet-700 dark:text-violet-300',
    bubble: 'bg-violet-500 text-white dark:text-zinc-950',
    border: 'border-violet-200 dark:border-violet-900/70',
  },
  skip: {
    text: 'text-brand-700 dark:text-brand-300',
    bubble: 'bg-brand-500 text-white dark:text-zinc-950',
    border: 'border-brand-300 dark:border-brand-800/80',
  },
}

const TONE_ICON: Record<Tone, typeof Check> = {
  cache: Zap,
  provider: Check,
  guard: ShieldAlert,
  fallback: Undo2,
  skip: CircleSlash,
}

/** One numbered row of the walkthrough: the plan until it runs, then the measured result. */
export function StepRow({
  index,
  plan,
  state,
  tone,
  children,
}: {
  index: number
  plan: PlanStep
  state: RowState
  tone?: Tone
  children?: ReactNode
}) {
  const Icon = tone ? TONE_ICON[tone] : Check
  return (
    <li className="relative" aria-current={state === 'running' ? 'step' : undefined}>
      <span
        className={cn(
          'absolute top-4 -left-11 grid size-8 place-items-center rounded-full text-xs font-semibold tabular-nums transition-colors duration-300',
          state === 'planned' && 'border border-zinc-200 bg-white text-zinc-400 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-500',
          state === 'running' && 'border-2 border-brand-500 bg-white text-brand-600 dark:bg-zinc-900 dark:text-brand-400',
          state === 'done' && cn('animate-scale-in shadow-soft', tone ? TONES[tone].bubble : 'bg-zinc-500 text-white'),
        )}
        aria-hidden
      >
        {state === 'running' ? <Loader2 className="size-4 animate-spin" /> : state === 'done' ? <Icon className="size-4" /> : index + 1}
      </span>
      {state === 'done' ? (
        <div className="animate-in">{children}</div>
      ) : (
        <div
          className={cn(
            'rounded-xl border px-5 py-4 transition-colors duration-300',
            state === 'running'
              ? 'border-brand-500/50 bg-brand-50/50 dark:bg-brand-500/5'
              : 'border-dashed border-zinc-200 dark:border-zinc-800',
          )}
        >
          <p className={cn('font-medium', state === 'planned' && 'text-zinc-500 dark:text-zinc-400')}>{plan.action}</p>
          <p className="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
            {state === 'running' ? 'Running through the gateway…' : plan.expect}
          </p>
        </div>
      )}
    </li>
  )
}

/** The measured result of one request: what happened, the route it took, and why. */
export function StepResult({ step, plan }: { step: DemoStep; plan: PlanStep }) {
  const story = describeStep(step)
  const tone = TONES[story.tone]
  const cost = Number(step.costInr)
  const saved = Number(step.savedInr)
  return (
    <div className={cn('rounded-xl border bg-white p-5 shadow-soft dark:bg-zinc-900/60', tone.border)}>
      <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
        <div className="min-w-0">
          <p className="text-xs font-medium tracking-wide text-zinc-500 uppercase">{plan.action}</p>
          <p className={cn('mt-1 font-semibold', tone.text)}>{story.headline}</p>
        </div>
        <div className="flex items-center gap-2 text-sm">
          <span className="rounded-md bg-zinc-100 px-2 py-0.5 font-mono font-semibold tabular-nums dark:bg-zinc-800">{ms(step.latencyMs)}</span>
          <span className="tabular-nums text-zinc-500">
            {saved > 0 ? <span className="text-emerald-700 dark:text-emerald-300">₹0 · saved {inr(saved)}</span> : inr(cost)}
          </span>
        </div>
      </div>

      {story.tone === 'guard' ? (
        <GuardCompare step={step} />
      ) : (
        <p className="mt-3 rounded-lg bg-zinc-50 px-3 py-2 text-sm dark:bg-zinc-950">
          <span className="text-zinc-500">Asked: </span>“{step.prompt}”
        </p>
      )}

      {story.tone === 'cache' && step.cacheOutcome === 'semantic' && step.comparedWith && (
        <SimilarityLine similarity={step.similarity} comparedWith={step.comparedWith} label="Matched the cached question" />
      )}

      <RouteFlow step={step} />

      {step.note && <p className="mt-3 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{step.note}</p>}

      {step.userSaw && (
        <details className="group mt-3 text-sm">
          <summary className="cursor-pointer text-zinc-500 select-none hover:text-zinc-700 dark:hover:text-zinc-300">
            Answer the customer received
          </summary>
          <p className="mt-2 rounded-lg bg-zinc-50 px-3 py-2 leading-relaxed dark:bg-zinc-950">{step.userSaw}</p>
        </details>
      )}
    </div>
  )
}

function SimilarityLine({ similarity, comparedWith, label }: { similarity: number | null; comparedWith?: string; label: string }) {
  const value = Math.max(0, Math.min(1, similarity ?? 0))
  return (
    <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1.5 text-sm text-zinc-500">
      <span>
        {label}
        {comparedWith && <span className="text-zinc-700 dark:text-zinc-300"> “{comparedWith}”</span>}
      </span>
      <span className="inline-flex items-center gap-2">
        <span className="h-1.5 w-24 overflow-hidden rounded-full bg-zinc-200 dark:bg-zinc-800" aria-hidden>
          <span className="block h-full rounded-full bg-brand-500" style={{ width: `${value * 100}%` }} />
        </span>
        <span className="font-semibold tabular-nums text-zinc-700 dark:text-zinc-300">{Math.round(value * 1000) / 10}% similar</span>
      </span>
    </div>
  )
}

/** The cached question and the new one side by side, with the one detail that differs marked. */
function GuardCompare({ step }: { step: DemoStep }) {
  const cached = step.comparedWith ?? ''
  const diff = differingWords(cached, step.prompt)
  const mark = (text: string, changed: string | undefined, tone: string) => {
    if (!changed) return text
    const at = text.indexOf(changed)
    if (at < 0) return text
    return (
      <>
        {text.slice(0, at)}
        <mark className={cn('rounded px-1 font-semibold', tone)}>{changed}</mark>
        {text.slice(at + changed.length)}
      </>
    )
  }
  return (
    <div className="mt-3 space-y-2 text-sm">
      <div className="grid gap-2 sm:grid-cols-2">
        <p className="rounded-lg bg-zinc-50 px-3 py-2 dark:bg-zinc-950">
          <span className="block text-xs text-zinc-500">In the cache</span>“
          {mark(cached, diff?.before, 'bg-zinc-200 text-zinc-800 dark:bg-zinc-700 dark:text-zinc-100')}”
        </p>
        <p className="rounded-lg bg-amber-50 px-3 py-2 ring-1 ring-amber-300/60 ring-inset dark:bg-amber-500/10 dark:ring-amber-700/50">
          <span className="block text-xs text-amber-700 dark:text-amber-300">Asked now</span>“
          {mark(step.prompt, diff?.after, 'bg-amber-200 text-amber-900 dark:bg-amber-500/30 dark:text-amber-100')}”
        </p>
      </div>
      <SimilarityLine similarity={step.similarity} label="Meaning: almost identical. A plain semantic cache would have reused the cached answer." />
    </div>
  )
}

const PROVIDER_NAMES: Record<string, string> = {
  'simulated-primary': 'Primary AI',
  'simulated-fallback': 'Backup AI',
}

function Chip({ tone, icon, children }: { tone: 'ok' | 'bad' | 'muted' | 'warn'; icon?: ReactNode; children: ReactNode }) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium ring-1 ring-inset',
        tone === 'ok' && 'bg-emerald-50 text-emerald-800 ring-emerald-600/20 dark:bg-emerald-500/10 dark:text-emerald-300 dark:ring-emerald-400/25',
        tone === 'bad' && 'bg-rose-50 text-rose-800 ring-rose-600/20 dark:bg-rose-500/10 dark:text-rose-300 dark:ring-rose-400/25',
        tone === 'warn' && 'bg-amber-50 text-amber-800 ring-amber-600/20 dark:bg-amber-500/10 dark:text-amber-300 dark:ring-amber-400/25',
        tone === 'muted' && 'bg-zinc-50 text-zinc-600 ring-zinc-500/15 dark:bg-zinc-800/60 dark:text-zinc-400 dark:ring-zinc-600/30',
      )}
    >
      {icon}
      {children}
    </span>
  )
}

/** The path the request took through the gateway, as chips joined by arrows. */
function RouteFlow({ step }: { step: DemoStep }) {
  const chips: ReactNode[] = []
  if (step.cacheOutcome === 'exact' || step.cacheOutcome === 'semantic') {
    chips.push(
      <Chip tone="ok" icon={<Database className="size-3" aria-hidden />}>
        Cache: answer found
      </Chip>,
    )
  } else if (step.cacheOutcome === 'guard_blocked') {
    chips.push(
      <Chip tone="warn" icon={<ShieldAlert className="size-3" aria-hidden />}>
        Cache: match refused
      </Chip>,
    )
  } else if (step.cacheOutcome === 'miss') {
    chips.push(
      <Chip tone="muted" icon={<Database className="size-3" aria-hidden />}>
        Cache: nothing similar
      </Chip>,
    )
  }
  for (const a of step.attempts) {
    const name = PROVIDER_NAMES[a.provider] ?? a.provider
    if (a.outcome === 'success') {
      chips.push(
        <Chip tone="ok" icon={<Check className="size-3" aria-hidden />}>
          {name} answered · {ms(a.latencyMs)}
        </Chip>,
      )
    } else if (a.outcome === 'skipped') {
      chips.push(
        <Chip tone="muted" icon={<CircleSlash className="size-3" aria-hidden />}>
          {name} skipped: circuit open
        </Chip>,
      )
    } else {
      chips.push(
        <Chip tone="bad" icon={<X className="size-3" aria-hidden />}>
          {name} failed{a.status ? ` (${a.status})` : ''}
        </Chip>,
      )
    }
  }
  if (chips.length === 0) return null
  return (
    <div className="mt-3 flex flex-wrap items-center gap-1.5" aria-label="Route through the gateway">
      <span className="mr-1 text-xs text-zinc-500">Route</span>
      {chips.map((chip, i) => (
        <Fragment key={i}>
          {i > 0 && <ArrowRight className="size-3.5 text-zinc-400" aria-hidden />}
          {chip}
        </Fragment>
      ))}
    </div>
  )
}

/** The primary provider's circuit breaker, filling up as failures are revealed. */
export function CircuitMeter({ steps, revealed }: { steps: DemoStep[]; revealed: number }) {
  const shown = steps.slice(0, revealed)
  const failures = shown.filter(primaryFailed).length
  const openAt = steps.findIndex((s) => s.note?.includes('Circuit: OPEN'))
  const threshold = openAt >= 0 ? steps.slice(0, openAt + 1).filter(primaryFailed).length : 5
  const open = shown.some((s) => primarySkipped(s) || s.note?.includes('Circuit: OPEN'))
  return (
    <div
      className={cn(
        // Sticky, so the state stays in view while the visitor reads the later requests.
        'sticky top-20 z-10 mt-4 flex flex-wrap items-center justify-between gap-4 rounded-xl border px-5 py-4 backdrop-blur transition-colors duration-500',
        open ? 'border-rose-300 bg-rose-50/90 dark:border-rose-900 dark:bg-rose-950/80' : 'border-zinc-200 bg-white/90 dark:border-zinc-800 dark:bg-zinc-900/90',
      )}
      role="status"
    >
      <div>
        <p className="text-xs font-medium tracking-wide text-zinc-500 uppercase">Primary AI provider · circuit breaker</p>
        <p className={cn('mt-1 font-semibold', open ? 'text-rose-700 dark:text-rose-300' : 'text-emerald-700 dark:text-emerald-300')}>
          {open ? 'Open: calls to the primary are blocked' : 'Closed: the primary is still being tried'}
        </p>
      </div>
      <div className="flex items-center gap-3">
        <div className="flex gap-1" aria-hidden>
          {Array.from({ length: threshold }, (_, i) => (
            <span
              key={i}
              className={cn('h-2.5 w-6 rounded-full transition-colors duration-300', i < failures ? 'bg-rose-500' : 'bg-zinc-200 dark:bg-zinc-800')}
            />
          ))}
        </div>
        <span className="text-sm tabular-nums text-zinc-600 dark:text-zinc-400">
          {Math.min(failures, threshold)} of {threshold} failures
        </span>
      </div>
    </div>
  )
}

function Highlighted({ text, values, tone }: { text: string; values: string[]; tone: 'raw' | 'restored' }) {
  const usable = values.filter(Boolean)
  if (usable.length === 0) return <>{text}</>
  const escaped = usable.map((v) => v.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  const parts = text.split(new RegExp(`(${escaped.join('|')})`, 'g'))
  return (
    <>
      {parts.map((part, i) =>
        usable.includes(part) ? (
          <mark
            key={i}
            className={cn(
              'rounded px-1 font-medium',
              tone === 'raw'
                ? 'bg-rose-100 text-rose-900 dark:bg-rose-500/20 dark:text-rose-200'
                : 'bg-emerald-100 text-emerald-900 dark:bg-emerald-500/20 dark:text-emerald-200',
            )}
          >
            {part}
          </mark>
        ) : (
          <Fragment key={i}>{part}</Fragment>
        ),
      )}
    </>
  )
}

function PiiPanel({ label, who, children, tone }: { label: string; who: string; children: ReactNode; tone: 'customer' | 'ai' | 'prahari' }) {
  return (
    <div
      className={cn(
        'rounded-xl border bg-white p-5 shadow-soft dark:bg-zinc-900/60',
        tone === 'customer' && 'border-emerald-200 dark:border-emerald-900/70',
        tone === 'ai' && 'border-violet-200 dark:border-violet-900/70',
        tone === 'prahari' && 'border-brand-300 dark:border-brand-800/80',
      )}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="font-semibold">{label}</p>
        <span className="text-xs text-zinc-500">{who}</span>
      </div>
      <div className="mt-3 text-sm leading-relaxed">{children}</div>
    </div>
  )
}

/** The content of each phase of the PII scenario. */
export function PiiPhase({ step, phase }: { step: DemoStep; phase: number }) {
  const pairs = placeholderValues(step.providerSaw ?? '', step.prompt)
  const values = pairs.map((p) => p.value)
  switch (phase) {
    case 0:
      return (
        <PiiPanel label="The customer's message" who="Seen by: the customer, then Prahari" tone="customer">
          <Highlighted text={step.prompt} values={values} tone="raw" />
        </PiiPanel>
      )
    case 1:
      return (
        <PiiPanel label="What leaves the gateway" who="Seen by: the AI provider" tone="prahari">
          <RedactedText text={step.providerSaw ?? ''} />
          {pairs.length > 0 && (
            <div className="mt-4 overflow-hidden rounded-lg border border-zinc-200 dark:border-zinc-800">
              <table className="w-full text-left text-sm">
                <thead className="bg-zinc-50 text-xs text-zinc-500 dark:bg-zinc-900">
                  <tr>
                    <th scope="col" className="px-3 py-2 font-medium">Placeholder sent</th>
                    <th scope="col" className="px-3 py-2 font-medium">Real value, kept inside Prahari</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-zinc-100 dark:divide-zinc-800">
                  {pairs.map((p) => (
                    <tr key={p.placeholder}>
                      <td className="px-3 py-2 font-mono text-xs">
                        <RedactedText text={p.placeholder} />
                      </td>
                      <td className="px-3 py-2">
                        <Highlighted text={p.value} values={[p.value]} tone="raw" />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </PiiPanel>
      )
    case 2:
      return (
        <PiiPanel label="The AI provider's answer" who="Written by: the AI provider" tone="ai">
          <RedactedText text={step.providerReplied ?? ''} />
        </PiiPanel>
      )
    default:
      return (
        <PiiPanel label="What the customer receives" who="Restored by: Prahari" tone="customer">
          <Highlighted text={step.userSaw ?? ''} values={values} tone="restored" />
        </PiiPanel>
      )
  }
}

/** What the run proved, with a way to see the same requests in the dashboard. */
export function ResultSummary({ trace, onRunAgain }: { trace: DemoTrace; onRunAgain: () => void }) {
  const stats = resultStats(trace, inr, ms)
  return (
    <div className="mt-6 animate-in rounded-2xl border border-brand-500/30 bg-brand-50/60 p-6 dark:bg-brand-500/10">
      <div className="flex items-start gap-3">
        <ShieldCheck className="mt-0.5 size-5 shrink-0 text-brand-600 dark:text-brand-400" aria-hidden />
        <div>
          <p className="text-xs font-semibold tracking-wide text-brand-700 uppercase dark:text-brand-300">What this run proved</p>
          <p className="mt-1 font-medium text-brand-950 dark:text-brand-50">{trace.summary}</p>
        </div>
      </div>
      <dl className="mt-5 grid gap-3 sm:grid-cols-3">
        {stats.map((s) => (
          <div key={s.label} className="rounded-xl bg-white/80 px-4 py-3 dark:bg-zinc-900/70">
            <dt className="text-xs text-zinc-500">{s.label}</dt>
            <dd className="mt-1 text-lg font-semibold tabular-nums">{s.value}</dd>
            {s.hint && <dd className="text-xs text-zinc-500">{s.hint}</dd>}
          </div>
        ))}
      </dl>
      <div className="mt-5 flex flex-wrap items-center gap-3">
        <Link
          to={`/login?demo=1&next=${encodeURIComponent('/app/requests')}`}
          className={cn(buttonVariants({ variant: 'primary', size: 'md' }), 'group')}
        >
          See these requests in the dashboard <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
        </Link>
        <button type="button" onClick={onRunAgain} className={buttonVariants({ variant: 'ghost', size: 'md' })}>
          Run it again
        </button>
      </div>
    </div>
  )
}
