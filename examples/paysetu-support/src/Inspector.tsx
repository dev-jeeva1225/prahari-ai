import { useEffect, useRef, useState, type ReactNode } from 'react'
import {
  AlertTriangle,
  ArrowUpRight,
  ChevronDown,
  Clock,
  Database,
  IndianRupee,
  MessageSquare,
  ShieldCheck,
  Shuffle,
  Sparkles,
  X,
  Zap,
} from 'lucide-react'
import type { GatewayMeta } from '../shared/types.ts'
import { cacheStory, headline, inr, piiSummary, pipeline, providerLabel, type Stage, type Tone } from './describe.ts'
import { cn } from './cn.ts'

export interface InspectorEntry {
  id: number
  question: string
  meta: GatewayMeta
  error: string | null
  /** ISO time; missing in chats saved by older versions. */
  at?: string
}

const timeFormat = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' })

const TEXT: Record<Tone, string> = {
  hit: 'text-emerald-700 dark:text-emerald-300',
  miss: 'text-sky-700 dark:text-sky-300',
  guard: 'text-amber-700 dark:text-amber-300',
  neutral: 'text-zinc-700 dark:text-zinc-200',
  error: 'text-rose-700 dark:text-rose-300',
  mask: 'text-guard-700 dark:text-guard-300',
  idle: 'text-zinc-400 dark:text-zinc-500',
}

const CHIP: Record<Tone, string> = {
  hit: 'bg-emerald-50 ring-emerald-600/20 dark:bg-emerald-500/10 dark:ring-emerald-400/25',
  miss: 'bg-sky-50 ring-sky-600/20 dark:bg-sky-500/10 dark:ring-sky-400/25',
  guard: 'bg-amber-50 ring-amber-600/25 dark:bg-amber-500/10 dark:ring-amber-400/25',
  neutral: 'bg-zinc-50 ring-zinc-500/15 dark:bg-zinc-800/80 dark:ring-zinc-400/15',
  error: 'bg-rose-50 ring-rose-600/20 dark:bg-rose-500/10 dark:ring-rose-400/25',
  mask: 'bg-guard-50 ring-guard-600/20 dark:bg-guard-500/10 dark:ring-guard-400/25',
  idle: 'bg-transparent ring-zinc-300/60 ring-dashed dark:ring-zinc-700',
}

const BAR: Record<Tone, string> = {
  hit: 'bg-emerald-500',
  miss: 'bg-sky-500',
  guard: 'bg-amber-500',
  neutral: 'bg-zinc-400',
  error: 'bg-rose-500',
  mask: 'bg-guard-500',
  idle: 'bg-zinc-300',
}

function ToneIcon({ tone, className }: { tone: Tone; className?: string }) {
  if (tone === 'hit') return <Zap className={className} aria-hidden />
  if (tone === 'guard') return <AlertTriangle className={className} aria-hidden />
  if (tone === 'error') return <AlertTriangle className={className} aria-hidden />
  if (tone === 'miss') return <Database className={className} aria-hidden />
  return <Sparkles className={className} aria-hidden />
}

/**
 * Under each answer: one button that says what happened, in a few words. Clicking it opens the
 * matching card in the panel, so the chat and the panel never feel like two separate apps.
 */
export function MetaStrip({
  meta,
  number,
  selected,
  onInspect,
}: {
  meta: GatewayMeta
  number: number
  selected: boolean
  onInspect: () => void
}) {
  const h = headline(meta, null)
  const pii = piiSummary(meta.redactionTypes)
  return (
    <button
      type="button"
      onClick={onInspect}
      aria-pressed={selected}
      aria-label={`What Prahari did for answer ${number}: ${h.text}`}
      title="See what Prahari did for this answer"
      className={cn(
        'group mt-1.5 flex max-w-full animate-[fade-up_0.4s_var(--ease-out-expo)_both] cursor-pointer flex-wrap items-center gap-1.5 rounded-lg px-1.5 py-1 text-left text-[11px] transition-colors',
        selected ? 'bg-guard-50 ring-1 ring-guard-500/30 dark:bg-guard-500/10' : 'hover:bg-zinc-100 dark:hover:bg-zinc-800/70',
      )}
    >
      <span className="inline-flex items-center gap-1 rounded-md bg-gradient-to-br from-guard-400 to-guard-600 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-white">
        <ShieldCheck className="size-3" aria-hidden />#{number}
      </span>
      <span className={cn('inline-flex items-center gap-1 font-medium', TEXT[h.tone])}>
        <ToneIcon tone={h.tone} className="size-3" />
        {cacheStory(meta).title}
      </span>
      {pii && (
        <span className={cn('inline-flex items-center gap-1 rounded-full px-1.5 py-px ring-1 ring-inset', CHIP.mask, TEXT.mask)}>
          <ShieldCheck className="size-3" aria-hidden />
          Masked {pii}
        </span>
      )}
      {meta.fallbacks > 0 && (
        <span className="inline-flex items-center gap-1 rounded-full bg-violet-50 px-1.5 py-px text-violet-700 ring-1 ring-inset ring-violet-600/20 dark:bg-violet-500/10 dark:text-violet-300">
          <Shuffle className="size-3" aria-hidden />
          Backup AI
        </span>
      )}
      <span className="inline-flex items-center gap-1 text-zinc-500 tabular-nums dark:text-zinc-400">
        <Clock className="size-3" aria-hidden />
        {meta.latencyMs} ms · {inr(meta.costInr)}
      </span>
      <span className="text-guard-600 opacity-0 transition-opacity group-hover:opacity-100 dark:text-guard-400" aria-hidden>
        Details →
      </span>
    </button>
  )
}

/** Counts up to the new value instead of jumping. */
function AnimatedNumber({ value }: { value: number }) {
  const [shown, setShown] = useState(value)
  const from = useRef(value)
  useEffect(() => {
    const start = performance.now()
    const begin = from.current
    let raf = 0
    const step = (now: number) => {
      const t = Math.min(1, (now - start) / 400)
      const eased = 1 - Math.pow(1 - t, 3)
      setShown(Math.round(begin + (value - begin) * eased))
      if (t < 1) raf = requestAnimationFrame(step)
      else from.current = value
    }
    raf = requestAnimationFrame(step)
    return () => cancelAnimationFrame(raf)
  }, [value])
  return <>{shown}</>
}

/**
 * The "behind the scenes" panel for the open chat: a summary, then one card per answer, newest
 * first. The selected card (or the newest) is expanded; the others show the outcome and the
 * four pipeline stages, which is enough to compare answers at a glance.
 */
export function Inspector({
  entries,
  selectedId,
  onSelect,
  onClose,
  className,
}: {
  entries: InspectorEntry[]
  /** The open card: null opens the newest, -1 closes all. */
  selectedId: number | null
  onSelect: (id: number) => void
  onClose?: () => void
  className?: string
}) {
  const answered = entries.filter((e) => !e.error)
  const cacheHits = answered.filter((e) => e.meta.cache === 'exact' || e.meta.cache === 'semantic').length
  const spent = answered.reduce((sum, e) => sum + (e.meta.costInr ?? 0), 0)
  const masked = entries.reduce((sum, e) => sum + e.meta.redactions, 0)
  const openId = selectedId ?? entries[0]?.id ?? null

  return (
    <aside
      aria-label="What Prahari did"
      className={cn(
        'flex min-h-0 flex-col overflow-hidden rounded-2xl border border-zinc-200/80 bg-white shadow-soft dark:border-zinc-800 dark:bg-zinc-900/70 dark:shadow-none',
        className,
      )}
    >
      <div className="relative border-b border-zinc-100 px-4 pb-3 pt-4 dark:border-zinc-800">
        <div className="pointer-events-none absolute inset-0 bg-[radial-gradient(24rem_8rem_at_0%_0%,rgb(20_159_136/0.12),transparent_70%)]" aria-hidden />
        <div className="relative flex items-start justify-between gap-3">
          <div>
            <p className="flex items-center gap-2 text-sm font-semibold">
              <span className="grid size-6 place-items-center rounded-md bg-gradient-to-br from-guard-400 to-guard-600 text-white shadow-sm">
                <ShieldCheck className="size-3.5" aria-hidden />
              </span>
              What Prahari did
            </p>
            <p className="mt-1 text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
              Behind the scenes of this chat. Customers never see this panel.
            </p>
          </div>
          {onClose && (
            <button
              type="button"
              onClick={onClose}
              aria-label="Close panel"
              className="grid size-8 shrink-0 cursor-pointer place-items-center rounded-lg text-zinc-500 hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
            >
              <X className="size-4" aria-hidden />
            </button>
          )}
        </div>
        <dl className="relative mt-3 grid grid-cols-4 divide-x divide-zinc-200/80 rounded-xl border border-zinc-200/80 bg-zinc-50/80 dark:divide-zinc-800 dark:border-zinc-800 dark:bg-zinc-950/50">
          <Counter label="Answers" value={<AnimatedNumber value={entries.length} />} />
          <Counter label="From cache" value={<AnimatedNumber value={cacheHits} />} tone="text-emerald-600 dark:text-emerald-400" />
          <Counter label="Masked" value={<AnimatedNumber value={masked} />} tone="text-guard-600 dark:text-guard-400" />
          <Counter label="AI cost" value={inr(spent)} />
        </dl>
      </div>

      <ol className="flex-1 space-y-2.5 overflow-y-auto p-3">
        {entries.length === 0 && <EmptyInspector />}
        {entries.map((e, i) => (
          <Entry
            key={e.id}
            entry={e}
            number={entries.length - i}
            open={e.id === openId}
            onToggle={() => onSelect(e.id === openId ? -1 : e.id)}
          />
        ))}
      </ol>
    </aside>
  )
}

function Counter({ label, value, tone }: { label: string; value: ReactNode; tone?: string }) {
  return (
    <div className="px-2 py-2 text-center">
      <dt className="text-[10px] font-medium uppercase tracking-wider text-zinc-500">{label}</dt>
      <dd className={cn('mt-0.5 font-mono text-sm font-semibold tabular-nums', tone)}>{value}</dd>
    </div>
  )
}

function EmptyInspector() {
  const steps = [
    { icon: MessageSquare, text: 'Ask a question, or pick one of the suggestions.' },
    { icon: ShieldCheck, text: 'Prahari masks personal data before the AI sees it.' },
    { icon: Zap, text: 'Repeat questions come from the cache: no AI call, ₹0.' },
    { icon: IndianRupee, text: 'Each answer gets a card here, with its time and cost.' },
  ]
  return (
    <li className="px-2 py-6">
      <p className="text-center text-sm font-medium">Nothing yet in this chat</p>
      <p className="mx-auto mt-1 max-w-64 text-center text-xs text-zinc-500 dark:text-zinc-400">What you will see here:</p>
      <ol className="mx-auto mt-4 max-w-72 space-y-2.5">
        {steps.map(({ icon: Icon, text }, i) => (
          <li key={text} className="flex animate-in items-start gap-2.5 text-xs text-zinc-600 dark:text-zinc-300" style={{ '--i': i } as React.CSSProperties}>
            <span className="grid size-6 shrink-0 place-items-center rounded-md bg-guard-50 text-guard-600 dark:bg-guard-500/10 dark:text-guard-400">
              <Icon className="size-3.5" aria-hidden />
            </span>
            <span className="pt-1">{text}</span>
          </li>
        ))}
      </ol>
    </li>
  )
}

function Entry({ entry, number, open, onToggle }: { entry: InspectorEntry; number: number; open: boolean; onToggle: () => void }) {
  const { meta } = entry
  const h = headline(meta, entry.error)
  const stages = pipeline(meta, entry.error)
  const story = cacheStory(meta)
  const pii = piiSummary(meta.redactionTypes)
  const ref = useRef<HTMLLIElement>(null)

  useEffect(() => {
    if (open) ref.current?.scrollIntoView?.({ block: 'nearest', behavior: 'smooth' })
  }, [open])

  return (
    <li
      ref={ref}
      className={cn(
        'relative animate-[scale-in_0.3s_var(--ease-out-expo)_both] overflow-hidden rounded-xl border bg-white text-sm transition-[box-shadow,border-color] dark:bg-zinc-900',
        open ? 'border-guard-500/40 shadow-soft ring-1 ring-guard-500/15' : 'border-zinc-200/80 hover:border-zinc-300 dark:border-zinc-800 dark:hover:border-zinc-700',
      )}
    >
      <span className={cn('absolute inset-y-0 left-0 w-1', BAR[h.tone])} aria-hidden />
      <button type="button" onClick={onToggle} aria-expanded={open} className="block w-full cursor-pointer p-3 pl-4 text-left">
        <span className="flex items-center gap-2">
          <span className="rounded-md bg-zinc-100 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300">#{number}</span>
          <span className="min-w-0 flex-1 truncate font-medium">“{entry.question}”</span>
          {entry.at && <span className="shrink-0 text-[11px] text-zinc-400">{timeFormat.format(new Date(entry.at))}</span>}
          <ChevronDown className={cn('size-4 shrink-0 text-zinc-400 transition-transform', open && 'rotate-180')} aria-hidden />
        </span>
        <span className={cn('mt-1.5 flex items-center gap-1.5 text-[13px] font-semibold', TEXT[h.tone])}>
          <ToneIcon tone={h.tone} className="size-3.5 shrink-0" />
          {h.text}
        </span>
        <Pipeline stages={stages} />
        <span className="mt-2 flex gap-3 font-mono text-[11px] text-zinc-500 dark:text-zinc-400">
          <span className="inline-flex items-center gap-1">
            <Clock className="size-3" aria-hidden /> {meta.latencyMs} ms
          </span>
          <span className="inline-flex items-center gap-1">
            <IndianRupee className="size-3" aria-hidden /> {inr(meta.costInr)}
          </span>
        </span>
      </button>

      {open && (
        <div className="animate-[fade-up_0.3s_var(--ease-out-expo)_both] space-y-2 border-t border-zinc-100 px-4 pb-3 pt-3 text-[13px] leading-relaxed text-zinc-600 dark:border-zinc-800 dark:text-zinc-300">
          <Detail label="Mask">
            {pii ? (
              <>
                <strong className="font-semibold text-zinc-900 dark:text-white">{pii}</strong> replaced with placeholders such as{' '}
                <code className="rounded bg-zinc-100 px-1 font-mono text-[11px] dark:bg-zinc-800">[AADHAAR_1]</code> before the message left PaySetu. The real
                values were put back in the answer.
              </>
            ) : (
              'No personal data in this message.'
            )}
          </Detail>
          <Detail label="Cache">{story.detail}</Detail>
          {meta.fallbacks > 0 && (
            <Detail label="Failover">The main AI provider failed {meta.fallbacks}×, so Prahari switched to the backup in the same request.</Detail>
          )}
          <Detail label="AI">
            {entry.error ? `Stopped: ${entry.error}` : <>Answered by {providerLabel(meta.provider)}.</>}
          </Detail>
          {meta.dashboardUrl && (
            <a
              href={meta.dashboardUrl}
              target="_blank"
              rel="noreferrer"
              className="group mt-1 inline-flex items-center gap-1 rounded-lg border border-guard-500/30 bg-guard-50 px-2.5 py-1 text-xs font-medium text-guard-700 transition-colors hover:border-guard-500/60 hover:bg-guard-100 dark:bg-guard-500/10 dark:text-guard-300 dark:hover:bg-guard-500/20"
            >
              Open in Prahari dashboard
              <ArrowUpRight className="size-3 transition-transform group-hover:-translate-y-0.5 group-hover:translate-x-0.5" aria-hidden />
            </a>
          )}
        </div>
      )}
    </li>
  )
}

/** Mask → Cache → AI → Restore, each with its result. */
function Pipeline({ stages }: { stages: Stage[] }) {
  return (
    <span className="mt-2.5 grid grid-cols-4 gap-1" aria-label={stages.map((s) => `${s.label}: ${s.status}`).join(', ')}>
      {stages.map((s) => (
        <span key={s.key} className={cn('min-w-0 rounded-md px-1.5 py-1 ring-1 ring-inset', CHIP[s.tone])} aria-hidden>
          <span className="block font-mono text-[9px] font-medium uppercase tracking-wider text-zinc-400">{s.label}</span>
          <span className={cn('block truncate text-[11px] font-semibold', TEXT[s.tone])}>{s.status}</span>
        </span>
      ))}
    </span>
  )
}

function Detail({ label, children }: { label: string; children: ReactNode }) {
  return (
    <p>
      <span className="mr-1.5 font-mono text-[10px] font-medium uppercase tracking-wider text-zinc-400">{label}</span>
      {children}
    </p>
  )
}
