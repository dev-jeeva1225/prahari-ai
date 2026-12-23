import { ms } from '@/lib/format'

function stageMs(v: number) {
  return v < 10 ? `${v.toFixed(2)} ms` : ms(v)
}

const stageLabels: Record<string, string> = {
  auth: 'Authenticate key',
  validate: 'Validate request',
  rate_limit: 'Rate limit',
  pii: 'PII redaction',
  cache: 'Cache lookup',
  budget: 'Budget reserve/settle',
  provider: 'Provider call',
  stream: 'Streaming to client',
  cache_store: 'Cache store',
  output_guard: 'Output guard',
  restore: 'PII restore',
}

/**
 * Stages drawn as sequential bars on one timeline, in pipeline order, each bar's width
 * proportional to its share of the total request latency.
 */
export function StageWaterfall({ timings, totalMs }: { timings: Record<string, number>; totalMs: number }) {
  // jsonb does not keep key order, so sort stages into pipeline order explicitly.
  const order = Object.keys(stageLabels)
  const rank = (k: string) => (order.indexOf(k) === -1 ? order.length : order.indexOf(k))
  const entries = Object.entries(timings).sort(([a], [b]) => rank(a) - rank(b))
  const measured = entries.reduce((sum, [, v]) => sum + v, 0)
  const total = Math.max(totalMs, measured, 1)
  const offsets = entries.map((_, i) => entries.slice(0, i).reduce((sum, [, v]) => sum + v, 0))

  if (entries.length === 0) return <p className="text-sm text-zinc-500">No stage timings recorded.</p>

  return (
    <div className="space-y-2" role="list" aria-label="Pipeline stage timings">
      {entries.map(([stage, value], i) => {
        const left = ((offsets[i] ?? 0) / total) * 100
        const width = Math.max((value / total) * 100, 0.4)
        return (
          <div
            key={stage}
            role="listitem"
            className="group grid grid-cols-[minmax(0,8rem)_1fr_4.5rem] items-center gap-3 rounded-md px-1 py-0.5 text-sm transition-colors hover:bg-zinc-50 sm:grid-cols-[10rem_1fr_4.5rem] dark:hover:bg-zinc-800/40"
          >
            <span className="truncate text-zinc-600 dark:text-zinc-300">{stageLabels[stage] ?? stage}</span>
            <div className="relative h-4 overflow-hidden rounded-full bg-zinc-100 dark:bg-zinc-800/80">
              <div
                className={`absolute inset-y-0 origin-left animate-[bar-grow_0.7s_var(--ease-out-expo)_both] rounded-full transition-[filter] group-hover:brightness-110 ${
                  stage === 'provider' || stage === 'stream'
                    ? 'bg-gradient-to-r from-sky-400 to-sky-500'
                    : 'bg-gradient-to-r from-brand-400 to-brand-500'
                }`}
                style={{ left: `${left}%`, width: `${Math.min(width, 100 - left)}%`, animationDelay: `${i * 70}ms` }}
              />
            </div>
            <span className="text-right tabular-nums text-zinc-600 dark:text-zinc-300">{stageMs(value)}</span>
          </div>
        )
      })}
      <p className="flex flex-wrap items-center gap-x-4 gap-y-1 pt-2 text-xs text-zinc-500">
        <span className="inline-flex items-center gap-1.5"><span className="size-2 rounded-full bg-brand-500" aria-hidden />Gateway</span>
        <span className="inline-flex items-center gap-1.5"><span className="size-2 rounded-full bg-sky-500" aria-hidden />Provider</span>
        <span className="ml-auto">
        Total {ms(totalMs)} · gateway overhead {stageMs(Math.max(0, measured - (timings.provider ?? 0) - (timings.stream ?? 0)))}</span>
      </p>
    </div>
  )
}
