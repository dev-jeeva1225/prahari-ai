import { useEffect, useRef, useState, type ReactNode } from 'react'
import {
  AlertTriangle,
  ArrowUpRight,
  Clock,
  Database,
  IndianRupee,
  Route,
  ShieldCheck,
  Shuffle,
  Sparkles,
  X,
  Zap,
} from 'lucide-react'
import type { GatewayMeta } from '../shared/types.ts'
import { cacheStory, inr, piiSummary, providerLabel, type CacheStory } from './describe.ts'
import { cn } from './cn.ts'

export interface InspectorEntry {
  id: number
  question: string
  meta: GatewayMeta
  error: string | null
}

const PILL: Record<CacheStory['tone'], string> = {
  hit: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20 dark:bg-emerald-500/10 dark:text-emerald-300 dark:ring-emerald-400/25',
  miss: 'bg-sky-50 text-sky-700 ring-sky-600/20 dark:bg-sky-500/10 dark:text-sky-300 dark:ring-sky-400/25',
  guard: 'bg-amber-50 text-amber-800 ring-amber-600/25 dark:bg-amber-500/10 dark:text-amber-300 dark:ring-amber-400/25',
  neutral: 'bg-zinc-100 text-zinc-700 ring-zinc-500/15 dark:bg-zinc-800 dark:text-zinc-300 dark:ring-zinc-400/15',
}

const ACCENT: Record<CacheStory['tone'], string> = {
  hit: 'before:bg-emerald-500',
  miss: 'before:bg-sky-500',
  guard: 'before:bg-amber-500',
  neutral: 'before:bg-zinc-400',
}

function CacheIcon({ tone, className }: { tone: CacheStory['tone']; className?: string }) {
  if (tone === 'hit') return <Zap className={className} aria-hidden />
  if (tone === 'guard') return <AlertTriangle className={className} aria-hidden />
  return <Database className={className} aria-hidden />
}

function Pill({ className, children, title }: { className: string; children: ReactNode; title?: string }) {
  return (
    <span title={title} className={cn('inline-flex items-center gap-1 rounded-full px-2 py-0.5 font-medium ring-1 ring-inset', className)}>
      {children}
    </span>
  )
}

/** Compact summary under each answer in the chat. */
export function MetaStrip({ meta }: { meta: GatewayMeta }) {
  const story = cacheStory(meta)
  const pii = piiSummary(meta.redactionTypes)
  return (
    <div className="mt-1.5 flex animate-[fade-up_0.4s_var(--ease-out-expo)_both] flex-wrap items-center gap-1.5 text-[11px]">
      <Pill className={PILL[story.tone]}>
        <CacheIcon tone={story.tone} className="size-3" />
        {story.title}
      </Pill>
      {pii && (
        <Pill className="bg-guard-50 text-guard-700 ring-guard-600/20 dark:bg-guard-500/10 dark:text-guard-300 dark:ring-guard-400/25">
          <ShieldCheck className="size-3" aria-hidden />
          Masked: {pii}
        </Pill>
      )}
      {meta.fallbacks > 0 && (
        <Pill className="bg-violet-50 text-violet-700 ring-violet-600/20 dark:bg-violet-500/10 dark:text-violet-300 dark:ring-violet-400/25">
          <Shuffle className="size-3" aria-hidden />
          Backup AI used
        </Pill>
      )}
      <span className="inline-flex items-center gap-1 text-zinc-500 dark:text-zinc-400">
        <Clock className="size-3" aria-hidden />
        {meta.latencyMs} ms
      </span>
      <span className="text-zinc-400 dark:text-zinc-500">·</span>
      <span className="font-medium tabular-nums text-zinc-600 dark:text-zinc-300">{inr(meta.costInr)}</span>
    </div>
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

/** The "behind the scenes" panel: what the gateway did for every message, newest first. */
export function Inspector({ entries, onClose, className }: { entries: InspectorEntry[]; onClose?: () => void; className?: string }) {
  const answered = entries.filter((e) => !e.error)
  const cacheHits = answered.filter((e) => e.meta.cache === 'exact' || e.meta.cache === 'semantic').length
  const spent = answered.reduce((sum, e) => sum + (e.meta.costInr ?? 0), 0)
  const masked = entries.reduce((sum, e) => sum + e.meta.redactions, 0)

  return (
    <aside
      aria-label="What Prahari did"
      className={cn(
        'flex min-h-0 flex-col overflow-hidden rounded-2xl border border-zinc-200/80 bg-white shadow-soft dark:border-zinc-800 dark:bg-zinc-900/70 dark:shadow-none',
        className,
      )}
    >
      <div className="relative border-b border-zinc-100 px-4 py-4 dark:border-zinc-800">
        <div className="pointer-events-none absolute inset-0 bg-[radial-gradient(24rem_8rem_at_0%_0%,rgb(20_159_136/0.12),transparent_70%)]" aria-hidden />
        <div className="relative flex items-start justify-between gap-3">
          <div>
            <p className="flex items-center gap-2 text-sm font-semibold">
              <span className="grid size-6 place-items-center rounded-md bg-gradient-to-br from-guard-400 to-guard-600 text-white shadow-sm">
                <ShieldCheck className="size-3.5" aria-hidden />
              </span>
              What Prahari did
              <span className="rounded-full bg-guard-50 px-1.5 py-0.5 font-mono text-[10px] font-medium uppercase tracking-wider text-guard-700 dark:bg-guard-500/10 dark:text-guard-300">
                gateway
              </span>
            </p>
            <p className="mt-1 text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
              Hidden from customers. PaySetu's server sends each message through Prahari, which guards and routes it.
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
        <dl className="relative mt-4 grid grid-cols-4 gap-2">
          <Counter label="Messages" value={<AnimatedNumber value={entries.length} />} />
          <Counter label="Cached" value={<AnimatedNumber value={cacheHits} />} tone="text-emerald-600 dark:text-emerald-400" />
          <Counter label="Masked" value={<AnimatedNumber value={masked} />} tone="text-guard-600 dark:text-guard-400" />
          <Counter label="AI cost" value={inr(spent)} />
        </dl>
      </div>

      <ol className="flex-1 space-y-3 overflow-y-auto p-4">
        {entries.length === 0 && <EmptyInspector />}
        {entries.map((e) => (
          <Entry key={e.id} entry={e} />
        ))}
      </ol>
    </aside>
  )
}

function Counter({ label, value, tone }: { label: string; value: ReactNode; tone?: string }) {
  return (
    <div className="rounded-lg border border-zinc-200/80 bg-zinc-50/80 px-2 py-2 text-center dark:border-zinc-800 dark:bg-zinc-950/60">
      <dt className="text-[10px] font-medium uppercase tracking-wider text-zinc-500">{label}</dt>
      <dd className={cn('mt-0.5 font-mono text-sm font-semibold tabular-nums', tone)}>{value}</dd>
    </div>
  )
}

function EmptyInspector() {
  return (
    <li className="flex flex-col items-center px-4 py-10 text-center">
      <div className="relative mb-4 h-16 w-24" aria-hidden>
        <span className="absolute left-0 top-4 grid size-10 -rotate-6 place-items-center rounded-xl border border-zinc-200 bg-white shadow-soft dark:border-zinc-700 dark:bg-zinc-800">
          <ShieldCheck className="size-5 text-guard-500" />
        </span>
        <span className="absolute left-7 top-0 z-10 grid size-10 place-items-center rounded-xl border border-zinc-200 bg-white shadow-soft dark:border-zinc-700 dark:bg-zinc-800">
          <Zap className="size-5 text-emerald-500" />
        </span>
        <span className="absolute right-0 top-4 grid size-10 rotate-6 place-items-center rounded-xl border border-zinc-200 bg-white shadow-soft dark:border-zinc-700 dark:bg-zinc-800">
          <Route className="size-5 text-sky-500" />
        </span>
      </div>
      <p className="text-sm font-medium">Waiting for the first message</p>
      <p className="mt-1 max-w-56 text-xs text-zinc-500 dark:text-zinc-400">
        Every step Prahari takes (masking, caching, routing, cost) appears here.
      </p>
    </li>
  )
}

function Entry({ entry }: { entry: InspectorEntry }) {
  const { meta } = entry
  const story = cacheStory(meta)
  const pii = piiSummary(meta.redactionTypes)
  return (
    <li
      className={cn(
        'relative animate-[scale-in_0.3s_var(--ease-out-expo)_both] overflow-hidden rounded-xl border border-zinc-200/80 bg-white p-3.5 pl-4 text-sm transition-shadow hover:shadow-soft dark:border-zinc-800 dark:bg-zinc-900',
        "before:absolute before:inset-y-0 before:left-0 before:w-1 before:content-['']",
        ACCENT[story.tone],
      )}
    >
      <p className="line-clamp-2 font-medium leading-snug">“{entry.question}”</p>
      <ol className="mt-3 space-y-0">
        <Step icon={<ShieldCheck className="size-3.5" aria-hidden />} tone={pii ? 'guard' : 'muted'} label="Mask">
          {pii ? (
            <>
              <strong className="font-semibold">Masked {pii}</strong> before it left PaySetu. The AI saw placeholders like{' '}
              <code className="rounded bg-zinc-100 px-1 font-mono text-[11px] dark:bg-zinc-800">[AADHAAR_1]</code>; real values were put back in the reply.
            </>
          ) : (
            'No personal data found in this message.'
          )}
        </Step>
        <Step icon={<CacheIcon tone={story.tone} className="size-3.5" />} tone={story.tone} label="Cache">
          <span className={cn('mr-1.5 inline-flex rounded-full px-2 py-0.5 text-[11px] font-medium ring-1 ring-inset', PILL[story.tone])}>{story.title}</span>
          <span className="text-zinc-600 dark:text-zinc-400">{story.detail}</span>
        </Step>
        {meta.fallbacks > 0 && (
          <Step icon={<Shuffle className="size-3.5" aria-hidden />} tone="violet" label="Failover">
            The main AI provider failed {meta.fallbacks}×, so Prahari switched to the backup automatically.
          </Step>
        )}
        <Step icon={<Sparkles className="size-3.5" aria-hidden />} tone="muted" label="Answer" last={!entry.error}>
          Answered by <strong className="font-semibold">{providerLabel(meta.provider)}</strong>
          <span className="mt-1.5 flex flex-wrap gap-x-3 gap-y-1 font-mono text-[11px] text-zinc-500 dark:text-zinc-400">
            <span className="inline-flex items-center gap-1">
              <Clock className="size-3" aria-hidden /> {meta.latencyMs} ms
            </span>
            <span className="inline-flex items-center gap-1">
              <IndianRupee className="size-3" aria-hidden /> cost {inr(meta.costInr)}
            </span>
          </span>
        </Step>
        {entry.error && (
          <Step icon={<AlertTriangle className="size-3.5" aria-hidden />} tone="error" label="Stopped" last>
            Stopped: {entry.error}
          </Step>
        )}
      </ol>
      {meta.dashboardUrl && (
        <a
          href={meta.dashboardUrl}
          target="_blank"
          rel="noreferrer"
          className="group mt-3 inline-flex items-center gap-1 rounded-lg border border-guard-500/30 bg-guard-50 px-2.5 py-1 text-xs font-medium text-guard-700 transition-colors hover:border-guard-500/60 hover:bg-guard-100 dark:bg-guard-500/10 dark:text-guard-300 dark:hover:bg-guard-500/20"
        >
          Open in Prahari dashboard
          <ArrowUpRight className="size-3 transition-transform group-hover:-translate-y-0.5 group-hover:translate-x-0.5" aria-hidden />
        </a>
      )}
    </li>
  )
}

const STEP_TONE: Record<string, string> = {
  hit: 'bg-emerald-50 text-emerald-600 ring-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-400',
  miss: 'bg-sky-50 text-sky-600 ring-sky-500/30 dark:bg-sky-500/10 dark:text-sky-400',
  guard: 'bg-guard-50 text-guard-600 ring-guard-500/30 dark:bg-guard-500/10 dark:text-guard-400',
  neutral: 'bg-zinc-100 text-zinc-500 ring-zinc-400/30 dark:bg-zinc-800 dark:text-zinc-400',
  muted: 'bg-zinc-100 text-zinc-500 ring-zinc-400/30 dark:bg-zinc-800 dark:text-zinc-400',
  violet: 'bg-violet-50 text-violet-600 ring-violet-500/30 dark:bg-violet-500/10 dark:text-violet-400',
  error: 'bg-rose-50 text-rose-600 ring-rose-500/30 dark:bg-rose-500/10 dark:text-rose-400',
}

function Step({ icon, tone, label, children, last }: { icon: ReactNode; tone: string; label: string; children: ReactNode; last?: boolean }) {
  // The cache step's amber "guard" tone means a refusal, not the teal guard brand.
  const ring = tone === 'guard' && label === 'Cache' ? 'bg-amber-50 text-amber-600 ring-amber-500/30 dark:bg-amber-500/10 dark:text-amber-400' : STEP_TONE[tone]
  return (
    <li className="relative flex gap-3 pb-3 last:pb-0">
      {!last && <span className="absolute left-[11px] top-6 bottom-0 w-px bg-zinc-200 dark:bg-zinc-800" aria-hidden />}
      <span className={cn('relative z-10 mt-0.5 grid size-6 shrink-0 place-items-center rounded-full ring-1 ring-inset', ring)}>{icon}</span>
      <div className="min-w-0 flex-1 text-[13px] leading-relaxed">
        <p className="mb-0.5 font-mono text-[10px] font-medium uppercase tracking-wider text-zinc-400">{label}</p>
        {children}
      </div>
    </li>
  )
}
