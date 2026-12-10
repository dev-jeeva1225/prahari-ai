import { ArrowUpRight, Database, ShieldCheck, Shuffle, Zap } from 'lucide-react'
import type { GatewayMeta } from '../shared/types.ts'
import { cacheStory, inr, piiSummary, providerLabel, type CacheStory } from './describe.ts'

export interface InspectorEntry {
  id: number
  question: string
  meta: GatewayMeta
  error: string | null
}

const TONE: Record<CacheStory['tone'], string> = {
  hit: 'bg-emerald-50 text-emerald-800 border-emerald-200',
  miss: 'bg-sky-50 text-sky-800 border-sky-200',
  guard: 'bg-amber-50 text-amber-800 border-amber-200',
  neutral: 'bg-slate-50 text-slate-700 border-slate-200',
}

/** One-line summary under each answer in the chat. */
export function MetaStrip({ meta }: { meta: GatewayMeta }) {
  const story = cacheStory(meta)
  const pii = piiSummary(meta.redactionTypes)
  return (
    <div className="mt-1 flex flex-wrap items-center gap-1.5 text-[11px] text-slate-500">
      <span className={`rounded border px-1.5 py-0.5 ${TONE[story.tone]}`}>{story.title}</span>
      {pii && <span className="rounded border border-guard-500/30 bg-teal-50 px-1.5 py-0.5 text-guard-600">Masked: {pii}</span>}
      {meta.fallbacks > 0 && <span className="rounded border border-violet-200 bg-violet-50 px-1.5 py-0.5 text-violet-800">Backup AI used</span>}
      <span>{meta.latencyMs} ms</span>
      <span>· {inr(meta.costInr)}</span>
    </div>
  )
}

/** The "behind the scenes" panel: what the gateway did for every message, newest first. */
export function Inspector({ entries }: { entries: InspectorEntry[] }) {
  const answered = entries.filter((e) => !e.error)
  const cacheHits = answered.filter((e) => e.meta.cache === 'exact' || e.meta.cache === 'semantic').length
  const spent = answered.reduce((sum, e) => sum + (e.meta.costInr ?? 0), 0)
  const masked = entries.reduce((sum, e) => sum + e.meta.redactions, 0)

  return (
    <aside aria-label="What Prahari did" className="flex min-h-0 flex-col rounded-2xl border border-teal-200 bg-white shadow-sm">
      <div className="border-b border-teal-100 bg-teal-50/60 px-4 py-3">
        <p className="flex items-center gap-2 font-semibold text-guard-600">
          <ShieldCheck className="size-4" aria-hidden /> What Prahari did
        </p>
        <p className="mt-0.5 text-xs text-slate-600">
          The customer never sees this. PaySetu's server sends each message to Prahari, which guards and routes it.
        </p>
        <dl className="mt-3 grid grid-cols-4 gap-2 text-center">
          <Stat label="Messages" value={String(entries.length)} />
          <Stat label="From cache" value={String(cacheHits)} />
          <Stat label="PII masked" value={String(masked)} />
          <Stat label="AI cost" value={inr(spent)} />
        </dl>
      </div>

      <ol className="flex-1 space-y-3 overflow-y-auto p-4">
        {entries.length === 0 && (
          <li className="text-sm text-slate-500">Send a message. Each step Prahari takes will appear here.</li>
        )}
        {entries.map((e) => (
          <Entry key={e.id} entry={e} />
        ))}
      </ol>
    </aside>
  )
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-lg bg-white px-1 py-1.5 shadow-sm">
      <dt className="text-[10px] uppercase tracking-wide text-slate-500">{label}</dt>
      <dd className="text-sm font-semibold tabular-nums">{value}</dd>
    </div>
  )
}

function Entry({ entry }: { entry: InspectorEntry }) {
  const { meta } = entry
  const story = cacheStory(meta)
  const pii = piiSummary(meta.redactionTypes)
  return (
    <li className="rounded-xl border border-slate-200 p-3 text-sm">
      <p className="line-clamp-2 font-medium">“{entry.question}”</p>
      <ul className="mt-2 space-y-2">
        <Step icon={<ShieldCheck className="size-4 text-guard-600" aria-hidden />}>
          {pii ? (
            <>
              <strong>Masked {pii}</strong> before it left PaySetu's control. The AI saw placeholders like{' '}
              <code className="rounded bg-slate-100 px-1 text-xs">[AADHAAR_1]</code>; the real values were put back into the reply.
            </>
          ) : (
            'No personal data found in this message.'
          )}
        </Step>
        <Step icon={<Database className="size-4 text-slate-500" aria-hidden />}>
          <span className={`mr-1 rounded border px-1.5 py-0.5 text-xs ${TONE[story.tone]}`}>{story.title}</span>
          <span className="text-slate-600">{story.detail}</span>
        </Step>
        {meta.fallbacks > 0 && (
          <Step icon={<Shuffle className="size-4 text-violet-600" aria-hidden />}>
            The main AI provider failed {meta.fallbacks}×, so Prahari switched to the backup automatically.
          </Step>
        )}
        <Step icon={<Zap className="size-4 text-amber-500" aria-hidden />}>
          Answered by <strong>{providerLabel(meta.provider)}</strong> in {meta.latencyMs} ms · cost {inr(meta.costInr)}
        </Step>
        {entry.error && <Step icon={<Shuffle className="size-4 text-red-500" aria-hidden />}>Stopped: {entry.error}</Step>}
      </ul>
      {meta.dashboardUrl && (
        <a
          href={meta.dashboardUrl}
          target="_blank"
          rel="noreferrer"
          className="mt-2 inline-flex items-center gap-1 text-xs font-medium text-guard-600 hover:underline"
        >
          Open in Prahari dashboard <ArrowUpRight className="size-3" aria-hidden />
        </a>
      )}
    </li>
  )
}

function Step({ icon, children }: { icon: React.ReactNode; children: React.ReactNode }) {
  return (
    <li className="flex gap-2">
      <span className="mt-0.5 shrink-0">{icon}</span>
      <span>{children}</span>
    </li>
  )
}
