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

  if (entries.length === 0) return <p className="text-sm text-slate-500">No stage timings recorded.</p>

  return (
    <div className="space-y-2" role="list" aria-label="Pipeline stage timings">
      {entries.map(([stage, value], i) => {
        const left = ((offsets[i] ?? 0) / total) * 100
        const width = Math.max((value / total) * 100, 0.4)
        return (
          <div key={stage} role="listitem" className="grid grid-cols-[10rem_1fr_4.5rem] items-center gap-3 text-sm">
            <span className="truncate text-slate-600 dark:text-slate-300">{stageLabels[stage] ?? stage}</span>
            <div className="relative h-5 rounded bg-slate-100 dark:bg-slate-800">
              <div
                className={`absolute inset-y-0 rounded ${stage === 'provider' || stage === 'stream' ? 'bg-sky-500' : 'bg-brand-500'}`}
                style={{ left: `${left}%`, width: `${Math.min(width, 100 - left)}%` }}
              />
            </div>
            <span className="text-right tabular-nums text-slate-600 dark:text-slate-300">{stageMs(value)}</span>
          </div>
        )
      })}
      <p className="pt-1 text-xs text-slate-500">
        Total {ms(totalMs)} · gateway overhead {stageMs(Math.max(0, measured - (timings.provider ?? 0) - (timings.stream ?? 0)))}
      </p>
    </div>
  )
}
