import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, Lock } from 'lucide-react'
import type { ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { AttemptBadge, CacheBadge, RedactionBadges, StatusBadge } from '@/components/badges'
import { StageWaterfall } from '@/components/charts/StageWaterfall'
import { Card, CardHeader, ErrorState, PageHeader, Skeleton } from '@/components/ui/primitives'
import { api } from '@/lib/api'
import { dateTime, inr, ms } from '@/lib/format'
import { RequestDetailSchema } from '@/lib/schemas'

export function RequestDetailPage() {
  const { id = '' } = useParams()
  const detail = useQuery({
    queryKey: ['request', id],
    queryFn: () => api.get(`/api/v1/requests/${encodeURIComponent(id)}`, RequestDetailSchema),
    enabled: id.length > 0,
  })

  const back = (
    <Link to="/app/requests" className="inline-flex items-center gap-1 text-sm font-medium text-brand-700 hover:underline dark:text-brand-400">
      <ArrowLeft className="size-4" aria-hidden /> All requests
    </Link>
  )

  if (detail.isPending) {
    return (
      <div className="space-y-4">
        {back}
        <Skeleton className="h-10 w-80" />
        <Skeleton className="h-48 w-full rounded-xl" />
      </div>
    )
  }
  if (detail.isError) {
    return (
      <div className="space-y-4">
        {back}
        <Card>
          <ErrorState error={detail.error} onRetry={() => void detail.refetch()} />
        </Card>
      </div>
    )
  }

  const { summary: s, fallbackChain, stageTimings, promptRedacted, responseRedacted, model } = detail.data

  return (
    <div className="space-y-6">
      {back}
      <PageHeader
        title={s.requestId}
        description={`${dateTime(s.createdAt)} · ${s.modelAlias}${model ? ` → ${model}` : ''}${s.streamed ? ' · streamed' : ''}`}
        action={<StatusBadge status={s.status} httpStatus={s.httpStatus} />}
      />

      <Card>
        <dl className="grid gap-x-6 gap-y-4 p-5 sm:grid-cols-2 lg:grid-cols-4">
          <Field label="Latency">{ms(s.latencyMs)}</Field>
          <Field label="Cache"><CacheBadge outcome={s.cacheOutcome} /></Field>
          <Field label="Similarity">{s.similarity != null ? s.similarity.toFixed(4) : '—'}</Field>
          <Field label="Provider">{s.provider ?? '—'}</Field>
          <Field label="Tokens (prompt / completion)">
            {s.promptTokens} / {s.completionTokens}
          </Field>
          <Field label="Cost">{inr(s.costInr)}</Field>
          <Field label="Saved by cache">{inr(s.savedInr)}</Field>
          <Field label="PII masked"><RedactionBadges counts={s.redactionCounts} /></Field>
          {s.errorCode && <Field label="Error">{s.errorCode}</Field>}
        </dl>
      </Card>

      <Card>
        <CardHeader title="Pipeline stages" description="Where the time went, in pipeline order." />
        <div className="p-5">
          <StageWaterfall timings={stageTimings} totalMs={s.latencyMs} />
        </div>
      </Card>

      <Card>
        <CardHeader title="Provider attempts" description="Fallback chain for this request." />
        <div className="p-5">
          {fallbackChain.length === 0 ? (
            <p className="text-sm text-slate-500">No provider call: answered from cache or rejected before routing.</p>
          ) : (
            <ol className="space-y-2">
              {fallbackChain.map((a, i) => (
                <li key={i} className="flex flex-wrap items-center gap-3 text-sm">
                  <span className="w-5 text-slate-400">{i + 1}.</span>
                  <AttemptBadge attempt={a} />
                  <span className="text-slate-500">{a.model ?? ''}</span>
                  {a.reason && <span className="text-slate-500">{a.reason}</span>}
                  <span className="ml-auto tabular-nums">{ms(a.latencyMs)}</span>
                </li>
              ))}
            </ol>
          )}
        </div>
      </Card>

      <Card>
        <CardHeader
          title="Content"
          description={
            <span className="inline-flex items-center gap-1">
              <Lock className="size-3.5" aria-hidden /> Stored redacted; raw values are never persisted.
            </span>
          }
        />
        <div className="grid gap-4 p-5 md:grid-cols-2">
          <ContentBlock title="Prompt (as the provider saw it)" text={promptRedacted} />
          <ContentBlock title="Response (before PII restore)" text={responseRedacted} />
        </div>
      </Card>
    </div>
  )
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-slate-500">{label}</dt>
      <dd className="mt-1 text-sm font-medium tabular-nums">{children}</dd>
    </div>
  )
}

function ContentBlock({ title, text }: { title: string; text: string | null }) {
  return (
    <div>
      <p className="text-xs font-medium uppercase tracking-wide text-slate-500">{title}</p>
      {text == null ? (
        <p className="mt-2 text-sm text-slate-500 italic">Content storage disabled by policy.</p>
      ) : (
        <pre className="mt-2 max-h-80 overflow-auto rounded-lg bg-slate-50 p-3 font-mono text-sm whitespace-pre-wrap break-words dark:bg-slate-950">{text}</pre>
      )}
    </div>
  )
}
