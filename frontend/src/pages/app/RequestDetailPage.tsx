import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, Clock, Coins, Cpu, Hash, Lock, PiggyBank, ShieldCheck, Sparkles } from 'lucide-react'
import type { CSSProperties, ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { CopyButton } from '@/components/CopyButton'
import { attemptLabel, attemptTone } from '@/components/attempts'
import { CacheBadge, RedactedText, RedactionBadges, StatusBadge } from '@/components/badges'
import { StageWaterfall } from '@/components/charts/StageWaterfall'
import { Badge, Card, CardHeader, ErrorState, Skeleton } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'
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
    <Link
      to="/app/requests"
      className="group inline-flex items-center gap-1.5 text-sm font-medium text-zinc-500 transition-colors hover:text-zinc-900 dark:text-zinc-400 dark:hover:text-white"
    >
      <ArrowLeft className="size-4 transition-transform group-hover:-translate-x-0.5" aria-hidden /> All requests
    </Link>
  )

  if (detail.isPending) {
    return (
      <div className="space-y-4">
        {back}
        <Skeleton className="h-10 w-80" />
        <Skeleton className="h-28 w-full rounded-xl" />
        <Skeleton className="h-56 w-full rounded-xl" />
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

  const { summary: s, fallbackChain, stageTimings, promptRedacted, responseRedacted, model, outputGuardAction, outputGuardHits } = detail.data

  const st = (i: number) => ({ '--i': i }) as CSSProperties

  return (
    <div className="space-y-6">
      {back}
      <header className="flex animate-in flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <p className="mb-1 text-xs font-semibold uppercase tracking-wider text-brand-700 dark:text-brand-300">Request</p>
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="break-all font-mono text-xl font-semibold tracking-tight sm:text-2xl">{s.requestId}</h1>
            <CopyButton value={s.requestId} label="Copy ID" />
          </div>
          <p className="mt-1.5 text-sm text-zinc-500 dark:text-zinc-400">
            {dateTime(s.createdAt)} · <span className="font-mono">{s.modelAlias}</span>
            {model ? <> → <span className="font-mono">{model}</span></> : null}
            {s.streamed ? ' · streamed' : ''}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <CacheBadge outcome={s.cacheOutcome} />
          <StatusBadge status={s.status} httpStatus={s.httpStatus} />
        </div>
      </header>

      <Card className="animate-in" style={st(1)}>
        <dl className="grid grid-cols-2 gap-x-6 gap-y-5 p-5 lg:grid-cols-4">
          <Field icon={Clock} label="Latency">{ms(s.latencyMs)}</Field>
          <Field icon={Sparkles} label="Similarity">{s.similarity != null ? s.similarity.toFixed(4) : '—'}</Field>
          <Field icon={Cpu} label="Provider"><span className="font-mono text-[13px]">{s.provider ?? '—'}</span></Field>
          <Field icon={Hash} label="Tokens in / out">
            {s.promptTokens} / {s.completionTokens}
          </Field>
          <Field icon={Coins} label="Cost">{inr(s.costInr)}</Field>
          <Field icon={PiggyBank} label="Saved by cache">
            <span className={cn(s.savedInr > 0 && 'text-brand-700 dark:text-brand-300')}>{inr(s.savedInr)}</span>
          </Field>
          <Field icon={ShieldCheck} label="PII masked"><RedactionBadges counts={s.redactionCounts} /></Field>
          {outputGuardAction && (
            <Field icon={ShieldCheck} label="Output guard">
              <Badge tone="amber">
                {outputGuardAction === 'MASK'
                  ? `${outputGuardHits} phrase${outputGuardHits === 1 ? '' : 's'} masked`
                  : 'Answer replaced'}
              </Badge>
            </Field>
          )}
          {s.errorCode && <Field label="Error"><Badge tone="red" className="font-mono">{s.errorCode}</Badge></Field>}
        </dl>
      </Card>

      <div className="grid gap-6 lg:grid-cols-5">
        <Card className="animate-in lg:col-span-3" style={st(2)}>
          <CardHeader title="Pipeline stages" description="Where the time went, in pipeline order." />
          <div className="p-5">
            <StageWaterfall timings={stageTimings} totalMs={s.latencyMs} />
          </div>
        </Card>

        <Card className="animate-in lg:col-span-2" style={st(3)}>
          <CardHeader title="Provider attempts" description="Fallback chain for this request." />
          <div className="p-5">
            {fallbackChain.length === 0 ? (
              <p className="text-sm text-zinc-500">No provider call: answered from cache or rejected before routing.</p>
            ) : (
              <ol className="relative space-y-4 border-l border-zinc-200 pl-5 dark:border-zinc-800">
                {fallbackChain.map((a, i) => {
                  const tone = attemptTone(a)
                  return (
                    <li key={i} className="relative">
                      <span
                        className={cn(
                          'absolute -left-[26px] top-1 grid size-3 place-items-center rounded-full ring-4 ring-white dark:ring-zinc-900',
                          tone === 'green' ? 'bg-emerald-500' : tone === 'amber' ? 'bg-amber-500' : 'bg-rose-500',
                        )}
                        aria-hidden
                      />
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <Badge tone={tone} title={a.reason ?? undefined}>{attemptLabel(a)}</Badge>
                        <span className="text-sm tabular-nums text-zinc-600 dark:text-zinc-400">{ms(a.latencyMs)}</span>
                      </div>
                      <p className="mt-1 font-mono text-xs text-zinc-500">
                        {a.model ?? ''}
                        {a.reason ? ` · ${a.reason}` : ''}
                      </p>
                    </li>
                  )
                })}
              </ol>
            )}
          </div>
        </Card>
      </div>

      <Card className="animate-in" style={st(4)}>
        <CardHeader
          title="Content"
          description={
            <span className="inline-flex items-center gap-1.5">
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

function Field({ label, children, icon: Icon }: { label: string; children: ReactNode; icon?: typeof Clock }) {
  return (
    <div>
      <dt className="flex items-center gap-1.5 text-xs font-medium text-zinc-500">
        {Icon && <Icon className="size-3.5" aria-hidden />}
        {label}
      </dt>
      <dd className="mt-1 text-sm font-semibold tabular-nums">{children}</dd>
    </div>
  )
}

function ContentBlock({ title, text }: { title: string; text: string | null }) {
  return (
    <div className="min-w-0">
      <p className="text-xs font-medium text-zinc-500">{title}</p>
      {text == null ? (
        <p className="mt-2 rounded-lg border border-dashed border-zinc-200 p-4 text-sm italic text-zinc-500 dark:border-zinc-800">
          Content storage disabled by policy.
        </p>
      ) : (
        <div className="mt-2 max-h-80 overflow-auto rounded-lg border border-zinc-200 bg-zinc-50 p-4 font-mono text-[13px] leading-relaxed dark:border-zinc-800 dark:bg-zinc-950">
          <RedactedText text={text} />
        </div>
      )}
    </div>
  )
}
