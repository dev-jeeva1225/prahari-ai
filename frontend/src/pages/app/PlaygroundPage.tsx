import { useMutation, useQuery } from '@tanstack/react-query'
import { ArrowRight, Eye, MessageSquareText, Send, UserRound } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { z } from 'zod'
import { AttemptBadge, CacheBadge, RedactedText, RedactionBadges } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { Badge, Card, CardHeader, EmptyState, Kbd, Label, PageHeader, Select, Toggle } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'
import { api, ApiError } from '@/lib/api'
import { inr, ms } from '@/lib/format'
import { DemoModelSchema, DemoStepSchema, type DemoStep } from '@/lib/schemas'

const examples = [
  'How do I reset my password?',
  'Please transfer ₹500 to Meera today',
  'Update my KYC: Aadhaar 2345 6789 0124, PAN ABCPE1234F, phone +91 98765 43210',
  'Refund my last order to UPI ravi.kumar@okaxis',
]

type HistoryItem = { at: string; model: string; step: DemoStep }

export function PlaygroundPage() {
  const models = useQuery({ queryKey: ['demo-models'], queryFn: () => api.get('/api/v1/demo/models', z.array(DemoModelSchema)) })
  const [message, setMessage] = useState('')
  const [model, setModel] = useState('prahari/fast')
  const [bypassCache, setBypassCache] = useState(false)
  const [history, setHistory] = useState<HistoryItem[]>([])

  const send = useMutation({
    mutationFn: (input: { message: string; model: string; bypassCache: boolean }) =>
      api.post('/api/v1/demo/playground', DemoStepSchema, input),
    onSuccess: (step, input) => setHistory((h) => [{ at: new Date().toISOString(), model: input.model, step }, ...h].slice(0, 20)),
  })

  const selected = models.data?.find((m) => m.id === model)

  function submit(e: FormEvent) {
    e.preventDefault()
    const text = message.trim()
    if (!text) return
    send.mutate({ message: text, model, bypassCache })
  }

  return (
    <div>
      <PageHeader
        title="Playground"
        description="Send a message through the full gateway pipeline as the demo tenant and see every decision it made."
      />

      <Card className="animate-in p-5">
        <form onSubmit={submit} className="space-y-4">
          <div className="space-y-2">
            <Label htmlFor="playground-message">Message</Label>
            <div className="relative">
            <textarea
              id="playground-message"
              rows={3}
              maxLength={4000}
              value={message}
              onChange={(e) => setMessage(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && (e.metaKey || e.ctrlKey)) submit(e)
              }}
              placeholder="Ask anything. Try including an Aadhaar number or a phone number."
              className="block w-full resize-y rounded-xl border border-zinc-200 bg-white px-3.5 py-3 pb-8 text-sm shadow-sm transition-[border-color,box-shadow] placeholder:text-zinc-400 hover:border-zinc-300 focus:border-brand-500 focus:ring-4 focus:ring-brand-500/15 focus:outline-none dark:border-zinc-700 dark:bg-zinc-950 dark:hover:border-zinc-600"
            />
            <span className="pointer-events-none absolute right-3 bottom-2.5 hidden items-center gap-1 text-[11px] text-zinc-400 sm:flex">
              <Kbd>⌘</Kbd>
              <Kbd>Enter</Kbd> to send
            </span>
            </div>
            <div className="flex flex-wrap gap-2">
              {examples.map((ex) => (
                <button
                  key={ex}
                  type="button"
                  onClick={() => setMessage(ex)}
                  className="cursor-pointer rounded-full border border-zinc-200 bg-white px-3 py-1 text-xs text-zinc-600 transition-all hover:-translate-y-px hover:border-brand-300 hover:text-brand-700 hover:shadow-sm active:translate-y-0 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-brand-500/50 dark:hover:text-brand-300"
                >
                  {ex.length > 40 ? `${ex.slice(0, 40)}…` : ex}
                </button>
              ))}
            </div>
          </div>
          <div className="flex flex-wrap items-end gap-4">
            <div className="space-y-1.5">
              <Label htmlFor="playground-model">Model</Label>
              <Select id="playground-model" value={model} onChange={(e) => setModel(e.target.value)}>
                {(models.data ?? [{ id: 'prahari/fast', real: false }]).map((m) => (
                  <option key={m.id} value={m.id}>
                    {m.id}
                    {m.real ? ' (uses real quota)' : ' (simulated)'}
                  </option>
                ))}
              </Select>
            </div>
            <div className="flex items-center gap-2 pb-2 text-sm">
              <Toggle label="Bypass cache" checked={bypassCache} onChange={setBypassCache} />
              Bypass cache
            </div>
            <Button type="submit" className="ml-auto" loading={send.isPending} disabled={!message.trim()}>
              <Send className="size-4" aria-hidden /> Send
            </Button>
          </div>
          {selected?.real && (
            <p className="text-xs text-amber-700 dark:text-amber-300">
              This model calls a real provider on a small shared daily quota. Simulated models are unlimited.
            </p>
          )}
          {send.isError && (
            <p role="alert" className="animate-in rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-sm text-rose-700 dark:border-rose-500/20 dark:bg-rose-500/10 dark:text-rose-300">
              {send.error instanceof ApiError && send.error.status === 429 ? `Slow down: ${send.error.message}` : send.error.message}
            </p>
          )}
        </form>
      </Card>

      <div className="mt-6 space-y-4" aria-live="polite">
        {history.length === 0 ? (
          <Card>
             <EmptyState icon={MessageSquareText} title="No messages yet" description="Results appear here, newest first. Send the same message twice to see a cache hit." />
          </Card>
        ) : (
          history.map((item) => <ResultCard key={item.step.requestId} item={item} />)
        )}
      </div>
    </div>
  )
}

function ResultCard({ item }: { item: HistoryItem }) {
  const { step } = item
  const fromCache = step.cacheOutcome === 'exact' || step.cacheOutcome === 'semantic'
  return (
    <Card className="animate-in overflow-hidden">
      <CardHeader
        title={<span className="font-mono text-xs text-zinc-500">{step.requestId}</span>}
        action={
          <div className="flex flex-wrap items-center justify-end gap-2">
            <CacheBadge outcome={step.cacheOutcome} />
            <Badge tone="blue">{step.provider ?? '—'}</Badge>
            <span
              className={cn(
                'rounded-md px-2 py-0.5 text-sm font-semibold tabular-nums',
                fromCache ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/10 dark:text-emerald-300' : 'text-zinc-700 dark:text-zinc-300',
              )}
            >
              {ms(step.latencyMs)}
            </span>
          </div>
        }
      />
      <div className="space-y-4 p-5 text-sm">
        <div className="flex gap-3">
          <span className="grid size-8 shrink-0 place-items-center rounded-full bg-zinc-100 text-zinc-500 dark:bg-zinc-800" aria-hidden>
            <UserRound className="size-4" />
          </span>
          <div className="min-w-0">
            <p className="text-xs font-medium text-zinc-500">
              You sent · <span className="font-mono">{item.model}</span>
            </p>
            <p className="mt-1 rounded-2xl rounded-tl-sm bg-zinc-100 px-3.5 py-2 break-words dark:bg-zinc-800">{step.prompt}</p>
          </div>
        </div>
        <div className="relative grid gap-4 md:grid-cols-2">
          <div className="rounded-xl border border-violet-200 bg-violet-50/60 p-3.5 dark:border-violet-500/20 dark:bg-violet-500/[0.07]">
            <p className="flex items-center gap-1.5 text-xs font-semibold text-violet-700 dark:text-violet-300">
              <Eye className="size-3.5" aria-hidden /> What the provider saw
            </p>
            <p className="mt-1.5 font-mono text-[13px] leading-relaxed">{step.providerSaw ? <RedactedText text={step.providerSaw} /> : '—'}</p>
          </div>
          <span
            className="absolute top-1/2 left-1/2 hidden size-7 -translate-x-1/2 -translate-y-1/2 place-items-center rounded-full border border-zinc-200 bg-white text-zinc-400 shadow-sm md:grid dark:border-zinc-700 dark:bg-zinc-900"
            aria-hidden
          >
            <ArrowRight className="size-3.5" />
          </span>
          <div className="rounded-xl border border-emerald-200 bg-emerald-50/60 p-3.5 dark:border-emerald-500/20 dark:bg-emerald-500/[0.07]">
            <p className="flex items-center gap-1.5 text-xs font-semibold text-emerald-700 dark:text-emerald-300">
              <MessageSquareText className="size-3.5" aria-hidden /> What you received
            </p>
            <p className="mt-1.5 leading-relaxed break-words">{step.userSaw ?? '—'}</p>
          </div>
        </div>
        <dl className="grid grid-cols-2 gap-3 rounded-xl bg-zinc-50 p-3.5 sm:grid-cols-4 dark:bg-zinc-950/50">
          <div>
            <dt className="text-xs text-zinc-500">Redactions</dt>
            <dd className="mt-1">
              <RedactionBadges counts={step.redactions} />
            </dd>
          </div>
          <div>
            <dt className="text-xs text-zinc-500">Cost (list price)</dt>
            <dd className="mt-1 tabular-nums">{inr(Number(step.costInr))}</dd>
          </div>
          <div>
            <dt className="text-xs text-zinc-500">Saved by cache</dt>
            <dd className="mt-1 tabular-nums">{inr(Number(step.savedInr))}</dd>
          </div>
          <div>
            <dt className="text-xs text-zinc-500">Similarity</dt>
            <dd className="mt-1 tabular-nums">{step.similarity != null ? step.similarity.toFixed(3) : '—'}</dd>
          </div>
        </dl>
        {step.attempts.length > 0 && (
          <div className="flex flex-wrap gap-2">
            {step.attempts.map((a, i) => (
              <AttemptBadge key={i} attempt={a} />
            ))}
          </div>
        )}
      </div>
    </Card>
  )
}
