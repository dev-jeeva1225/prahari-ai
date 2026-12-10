import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { KeyRound, Plus, RotateCw, ShieldAlert, Wallet, XCircle } from 'lucide-react'
import { useState, type CSSProperties, type FormEvent } from 'react'
import { z } from 'zod'
import { useMe } from '@/auth/useAuth'
import { CopyButton } from '@/components/CopyButton'
import { Dialog } from '@/components/Dialog'
import { Button } from '@/components/ui/button'
import { Badge, Card, EmptyState, ErrorState, Input, Label, PageHeader, Select, Skeleton } from '@/components/ui/primitives'
import { useToast } from '@/components/ui/use-toast'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { inr, relativeTime } from '@/lib/format'
import { CreatedKeySchema, KeySchema, PolicySchema, type ApiKey, type Policy } from '@/lib/schemas'

const keysQuery = { queryKey: ['keys'], queryFn: () => api.get('/api/v1/keys', z.array(KeySchema)) }
const policiesQuery = { queryKey: ['policies'], queryFn: () => api.get('/api/v1/policies', z.array(PolicySchema)) }

/** Optional rupee amount: empty string means "no limit". */
function parseLimit(value: string): number | null {
  const trimmed = value.trim()
  if (trimmed === '') return null
  const n = Number(trimmed)
  return Number.isFinite(n) && n >= 0 ? n : NaN
}

export function KeysPage() {
  const me = useMe()
  const canWrite = me.data?.canWrite ?? false
  const keys = useQuery(keysQuery)
  const policies = useQuery(policiesQuery)
  const [createOpen, setCreateOpen] = useState(false)
  const [revealed, setRevealed] = useState<{ title: string; plaintext: string } | null>(null)
  const [budgetKey, setBudgetKey] = useState<ApiKey | null>(null)
  const [revokeKey, setRevokeKey] = useState<ApiKey | null>(null)
  const qc = useQueryClient()
  const { toast } = useToast()

  const rotate = useMutation({
    mutationFn: (id: string) => api.post(`/api/v1/keys/${id}/rotate`, CreatedKeySchema),
    onSuccess: (created) => {
      void qc.invalidateQueries({ queryKey: ['keys'] })
      setRevealed({ title: `New key for “${created.key.name}”`, plaintext: created.plaintext })
      toast({ title: 'Key rotated', description: 'The old key stops working now.', tone: 'success' })
    },
  })

  const policyName = (id: string) => policies.data?.find((p) => p.id === id)?.name ?? 'unknown policy'

  return (
    <div>
      <PageHeader
        title="API keys & budgets"
        description="Each application gets its own key, policy and spend limits. Keys are stored only as hashes."
        action={
          canWrite && (
            <Button onClick={() => setCreateOpen(true)} disabled={!policies.data?.length}>
              <Plus className="size-4" aria-hidden /> Create key
            </Button>
          )
        }
      />

      {rotate.isError && (
        <p role="alert" className="mb-4 rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700 dark:bg-rose-950 dark:text-rose-300">
          {rotate.error.message}
        </p>
      )}

      <Card className="animate-in overflow-hidden">
        {keys.isPending ? (
          <div className="space-y-3 p-5">
            <Skeleton className="h-20" />
            <Skeleton className="h-20" />
          </div>
        ) : keys.isError ? (
          <ErrorState error={keys.error} onRetry={() => void keys.refetch()} />
        ) : keys.data.length === 0 ? (
          <EmptyState
            icon={KeyRound}
            title="No API keys yet"
            description="Create a key and point your OpenAI SDK at Prahari."
            action={
              canWrite && policies.data?.length ? (
                <Button size="sm" className="mt-2" onClick={() => setCreateOpen(true)}>
                  <Plus className="size-4" aria-hidden /> Create your first key
                </Button>
              ) : undefined
            }
          />
        ) : (
          <ul className="divide-y divide-zinc-100 dark:divide-zinc-800">
            {keys.data.map((k, i) => (
              <li
                key={k.id}
                style={{ '--i': i } as CSSProperties}
                className={cn(
                  'flex animate-in flex-col gap-4 p-5 transition-colors hover:bg-zinc-50/70 lg:flex-row lg:items-center dark:hover:bg-zinc-800/30',
                  k.status !== 'ACTIVE' && 'opacity-60',
                )}
              >
                <div className="flex min-w-0 flex-1 items-start gap-3">
                  <span
                    className={cn(
                      'grid size-10 shrink-0 place-items-center rounded-xl ring-1 ring-inset',
                      k.status === 'ACTIVE'
                        ? 'bg-brand-50 text-brand-600 ring-brand-500/20 dark:bg-brand-500/10 dark:text-brand-400'
                        : 'bg-zinc-100 text-zinc-400 ring-zinc-500/10 dark:bg-zinc-800',
                    )}
                    aria-hidden
                  >
                    <KeyRound className="size-5" />
                  </span>
                  <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-semibold">{k.name}</span>
                    <Badge tone={k.status === 'ACTIVE' ? 'green' : 'neutral'} dot>{k.status.toLowerCase()}</Badge>
                    <Badge tone="blue">{policyName(k.policyId)}</Badge>
                  </div>
                  <p className="mt-1 font-mono text-sm text-zinc-500">{k.prefix}••••••••</p>
                  <p className="mt-0.5 text-xs text-zinc-500">
                    Created {relativeTime(k.createdAt)} · last used {relativeTime(k.lastUsedAt)}
                  </p>
                  </div>
                </div>
                <div className="grid w-full gap-3 sm:grid-cols-2 lg:w-96">
                  <BudgetBar label="Today" limit={k.dailyLimitInr} usage={k.usage.find((u) => u.periodType === 'DAY')} />
                  <BudgetBar label="This month" limit={k.monthlyLimitInr} usage={k.usage.find((u) => u.periodType === 'MONTH')} />
                </div>
                {canWrite && k.status === 'ACTIVE' && (
                  <div className="flex flex-wrap gap-2">
                    <Button variant="secondary" size="sm" onClick={() => setBudgetKey(k)}>
                      <Wallet className="size-4" aria-hidden /> Budget
                    </Button>
                    <Button variant="secondary" size="sm" loading={rotate.isPending && rotate.variables === k.id} onClick={() => rotate.mutate(k.id)}>
                      <RotateCw className="size-4" aria-hidden /> Rotate
                    </Button>
                    <Button variant="ghost" size="sm" className="text-rose-600 hover:bg-rose-50 hover:text-rose-700 dark:text-rose-400 dark:hover:bg-rose-500/10" onClick={() => setRevokeKey(k)}>
                      <XCircle className="size-4" aria-hidden /> Revoke
                    </Button>
                  </div>
                )}
              </li>
            ))}
          </ul>
        )}
      </Card>

      {createOpen && policies.data && (
        <CreateKeyDialog
          policies={policies.data}
          onClose={() => setCreateOpen(false)}
          onCreated={(name, plaintext) => {
            setCreateOpen(false)
            setRevealed({ title: `Key “${name}” created`, plaintext })
            toast({ title: 'Key created', description: name, tone: 'success' })
          }}
        />
      )}
      {budgetKey && <BudgetDialog apiKey={budgetKey} onClose={() => setBudgetKey(null)} />}
      {revokeKey && <RevokeDialog apiKey={revokeKey} onClose={() => setRevokeKey(null)} />}
      <Dialog open={revealed !== null} onClose={() => setRevealed(null)} title={revealed?.title ?? ''} footer={<Button onClick={() => setRevealed(null)}>I have saved it</Button>}>
        <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2.5 text-sm text-amber-900 dark:border-amber-500/20 dark:bg-amber-500/10 dark:text-amber-200">
          <ShieldAlert className="mt-0.5 size-4 shrink-0" aria-hidden />
          Copy this key now. It is shown only once; Prahari stores only a hash and cannot show it again.
        </div>
        <div className="flex items-center gap-2">
          <code className="min-w-0 flex-1 truncate rounded-lg border border-zinc-200 bg-zinc-50 px-3 py-2 font-mono text-sm select-all dark:border-zinc-800 dark:bg-zinc-950" data-testid="plaintext-key">
            {revealed?.plaintext}
          </code>
          {revealed && <CopyButton value={revealed.plaintext} />}
        </div>
      </Dialog>
    </div>
  )
}

function BudgetBar({ label, limit, usage }: { label: string; limit: number | null; usage?: { spentInr: number; reservedInr: number } }) {
  if (limit == null) {
    return (
      <div>
        <p className="text-xs text-zinc-500">{label}</p>
        <p className="mt-1 text-sm text-zinc-400">No limit</p>
      </div>
    )
  }
  const used = (usage?.spentInr ?? 0) + (usage?.reservedInr ?? 0)
  const ratio = limit === 0 ? 1 : Math.min(1, used / limit)
  const tone =
    ratio >= 0.9 ? 'from-rose-400 to-rose-500' : ratio >= 0.7 ? 'from-amber-400 to-amber-500' : 'from-brand-400 to-brand-500'
  return (
    <div>
      <div className="flex justify-between text-xs text-zinc-500">
        <span>{label}</span>
        <span className="tabular-nums">
          <span className="font-medium text-zinc-700 dark:text-zinc-300">{inr(used)}</span> / {inr(limit)}
        </span>
      </div>
      <div
        className="mt-1.5 h-2 overflow-hidden rounded-full bg-zinc-100 dark:bg-zinc-800"
        role="progressbar"
        aria-label={`${label} budget used`}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={Math.round(ratio * 100)}
      >
        <div
          className={`h-full origin-left animate-[bar-grow_0.8s_var(--ease-out-expo)_both] rounded-full bg-gradient-to-r ${tone}`}
          style={{ width: `${ratio * 100}%` }}
        />
      </div>
    </div>
  )
}

function CreateKeyDialog({ policies, onClose, onCreated }: { policies: Policy[]; onClose: () => void; onCreated: (name: string, plaintext: string) => void }) {
  const qc = useQueryClient()
  const [name, setName] = useState('')
  const [policyId, setPolicyId] = useState(policies[0]?.id ?? '')
  const [daily, setDaily] = useState('')
  const [monthly, setMonthly] = useState('')
  const create = useMutation({
    mutationFn: () =>
      api.post('/api/v1/keys', CreatedKeySchema, {
        name: name.trim(),
        policyId,
        dailyLimitInr: parseLimit(daily),
        monthlyLimitInr: parseLimit(monthly),
      }),
    onSuccess: (created) => {
      void qc.invalidateQueries({ queryKey: ['keys'] })
      onCreated(created.key.name, created.plaintext)
    },
  })
  const invalidLimits = Number.isNaN(parseLimit(daily)) || Number.isNaN(parseLimit(monthly))

  function submit(e: FormEvent) {
    e.preventDefault()
    if (!name.trim() || invalidLimits) return
    create.mutate()
  }

  return (
    <Dialog
      open
      onClose={onClose}
      title="Create API key"
      description="One key per application makes spend and traffic easy to attribute."
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="create-key" loading={create.isPending} disabled={!name.trim() || invalidLimits}>
            Create key
          </Button>
        </>
      }
    >
      <form id="create-key" onSubmit={submit} className="space-y-4">
        <div className="space-y-1.5">
          <Label htmlFor="key-name">Name</Label>
          <Input id="key-name" placeholder="support-bot-prod" maxLength={80} value={name} onChange={(e) => setName(e.target.value)} />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="key-policy">Policy</Label>
          <Select id="key-policy" className="w-full" value={policyId} onChange={(e) => setPolicyId(e.target.value)}>
            {policies.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name} ({p.piiMode.toLowerCase()} PII)
              </option>
            ))}
          </Select>
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="key-daily" hint="Empty = no limit">Daily limit (₹)</Label>
            <Input id="key-daily" inputMode="decimal" value={daily} onChange={(e) => setDaily(e.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="key-monthly" hint="Empty = no limit">Monthly limit (₹)</Label>
            <Input id="key-monthly" inputMode="decimal" value={monthly} onChange={(e) => setMonthly(e.target.value)} />
          </div>
        </div>
        {invalidLimits && <p className="text-sm text-rose-600">Limits must be non-negative numbers.</p>}
        {create.isError && (
          <p role="alert" className="text-sm text-rose-600">
            {create.error.message}
          </p>
        )}
      </form>
    </Dialog>
  )
}

function BudgetDialog({ apiKey, onClose }: { apiKey: ApiKey; onClose: () => void }) {
  const qc = useQueryClient()
  const { toast } = useToast()
  const [daily, setDaily] = useState(apiKey.dailyLimitInr?.toString() ?? '')
  const [monthly, setMonthly] = useState(apiKey.monthlyLimitInr?.toString() ?? '')
  const save = useMutation({
    mutationFn: () =>
      api.put(`/api/v1/keys/${apiKey.id}/budget`, KeySchema, {
        dailyLimitInr: parseLimit(daily),
        monthlyLimitInr: parseLimit(monthly),
      }),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['keys'] })
      toast({ title: 'Budget saved', description: apiKey.name, tone: 'success' })
      onClose()
    },
  })
  const invalid = Number.isNaN(parseLimit(daily)) || Number.isNaN(parseLimit(monthly))
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Budget for “${apiKey.name}”`}
      description="Requests that would exceed a limit get 429 insufficient_quota. New limits apply immediately."
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button loading={save.isPending} disabled={invalid} onClick={() => save.mutate()}>
            Save
          </Button>
        </>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <div className="space-y-1.5">
          <Label htmlFor="budget-daily" hint="Empty = no limit">Daily limit (₹)</Label>
          <Input id="budget-daily" inputMode="decimal" value={daily} onChange={(e) => setDaily(e.target.value)} />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="budget-monthly" hint="Empty = no limit">Monthly limit (₹)</Label>
          <Input id="budget-monthly" inputMode="decimal" value={monthly} onChange={(e) => setMonthly(e.target.value)} />
        </div>
      </div>
      {invalid && <p className="text-sm text-rose-600">Limits must be non-negative numbers.</p>}
      {save.isError && (
        <p role="alert" className="text-sm text-rose-600">
          {save.error.message}
        </p>
      )}
    </Dialog>
  )
}

function RevokeDialog({ apiKey, onClose }: { apiKey: ApiKey; onClose: () => void }) {
  const qc = useQueryClient()
  const { toast } = useToast()
  const revoke = useMutation({
    mutationFn: () => api.post(`/api/v1/keys/${apiKey.id}/revoke`, KeySchema),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['keys'] })
      toast({ title: 'Key revoked', description: apiKey.name, tone: 'error' })
      onClose()
    },
  })
  return (
    <Dialog
      open
      onClose={onClose}
      title={`Revoke “${apiKey.name}”?`}
      description="Applications using this key will get 401 errors immediately. This cannot be undone."
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="danger" loading={revoke.isPending} onClick={() => revoke.mutate()}>
            Revoke key
          </Button>
        </>
      }
    >
      <p className="font-mono text-sm text-zinc-500">{apiKey.prefix}••••••••</p>
      {revoke.isError && (
        <p role="alert" className="text-sm text-rose-600">
          {revoke.error.message}
        </p>
      )}
    </Dialog>
  )
}
