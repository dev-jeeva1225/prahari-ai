import { useMutation, useQuery } from '@tanstack/react-query'
import { Send } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { z } from 'zod'
import { AttemptBadge, CacheBadge, RedactionBadges } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { Badge, Card, CardHeader, EmptyState, Label, PageHeader, Select, Toggle } from '@/components/ui/primitives'
import { api, ApiError } from '@/lib/api'
import { inr, ms } from '@/lib/format'
import { DemoModelSchema, DemoStepSchema, type DemoStep } from '@/lib/schemas'

const examples = [
  'How do I reset my password?',
  'Please transfer ₹500 to Ravi today',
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

      <Card className="p-5">
        <form onSubmit={submit} className="space-y-4">
          <div className="space-y-1.5">
            <Label htmlFor="playground-message">Message</Label>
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
              className="w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm shadow-sm dark:border-slate-700 dark:bg-slate-950"
            />
            <div className="flex flex-wrap gap-2">
              {examples.map((ex) => (
                <button
                  key={ex}
                  type="button"
                  onClick={() => setMessage(ex)}
                  className="cursor-pointer rounded-full border border-slate-200 px-3 py-1 text-xs text-slate-600 hover:bg-slate-50 dark:border-slate-700 dark:text-slate-300 dark:hover:bg-slate-800"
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
            <p role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700 dark:bg-rose-950 dark:text-rose-300">
              {send.error instanceof ApiError && send.error.status === 429 ? `Slow down: ${send.error.message}` : send.error.message}
            </p>
          )}
        </form>
      </Card>

      <div className="mt-6 space-y-4" aria-live="polite">
        {history.length === 0 ? (
          <Card>
            <EmptyState title="No messages yet" description="Results appear here, newest first. Send the same message twice to see a cache hit." />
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
    <Card>
      <CardHeader
        title={<span className="font-mono text-xs text-slate-500">{step.requestId}</span>}
        action={
          <div className="flex flex-wrap items-center justify-end gap-2">
            <CacheBadge outcome={step.cacheOutcome} />
            <Badge tone="blue">{step.provider ?? '—'}</Badge>
            <span className={`text-sm font-semibold tabular-nums ${fromCache ? 'text-emerald-600' : ''}`}>{ms(step.latencyMs)}</span>
          </div>
        }
      />
      <div className="space-y-4 p-5 text-sm">
        <div>
          <p className="text-xs font-semibold tracking-wide text-slate-500 uppercase">You sent ({item.model})</p>
          <p className="mt-1">{step.prompt}</p>
        </div>
        <div className="grid gap-4 md:grid-cols-2">
          <div className="rounded-lg border border-violet-200 bg-violet-50/60 p-3 dark:border-violet-900 dark:bg-violet-950/40">
            <p className="text-xs font-semibold tracking-wide text-slate-500 uppercase">What the provider saw</p>
            <p className="mt-1 font-mono break-words">{step.providerSaw ?? '—'}</p>
          </div>
          <div className="rounded-lg border border-emerald-200 bg-emerald-50/60 p-3 dark:border-emerald-900 dark:bg-emerald-950/40">
            <p className="text-xs font-semibold tracking-wide text-slate-500 uppercase">What you received</p>
            <p className="mt-1 break-words">{step.userSaw ?? '—'}</p>
          </div>
        </div>
        <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <div>
            <dt className="text-xs text-slate-500">Redactions</dt>
            <dd className="mt-1">
              <RedactionBadges counts={step.redactions} />
            </dd>
          </div>
          <div>
            <dt className="text-xs text-slate-500">Cost (list price)</dt>
            <dd className="mt-1 tabular-nums">{inr(Number(step.costInr))}</dd>
          </div>
          <div>
            <dt className="text-xs text-slate-500">Saved by cache</dt>
            <dd className="mt-1 tabular-nums">{inr(Number(step.savedInr))}</dd>
          </div>
          <div>
            <dt className="text-xs text-slate-500">Similarity</dt>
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
