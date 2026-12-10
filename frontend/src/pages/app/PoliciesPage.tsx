import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { History, Plus, ShieldHalf, Trash2 } from 'lucide-react'
import { useState, type FormEvent, type ReactNode } from 'react'
import { z } from 'zod'
import { useMe } from '@/auth/useAuth'
import { Dialog } from '@/components/Dialog'
import { Button } from '@/components/ui/button'
import { Badge, Card, CardHeader, EmptyState, ErrorState, Input, Label, PageHeader, Skeleton, Toggle } from '@/components/ui/primitives'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { relativeTime } from '@/lib/format'
import { AuditEventSchema, DemoModelSchema, PiiTypes, PolicySchema, type Policy } from '@/lib/schemas'

type PolicyInput = Omit<Policy, 'id' | 'tenantId'>
type PiiMode = Policy['piiMode']
type PiiType = (typeof PiiTypes)[number]

const piiModes: { value: PiiMode; title: string; body: string }[] = [
  { value: 'REDACT', title: 'Redact', body: 'Mask personal data before the call and restore it in the reply. Recommended.' },
  { value: 'BLOCK', title: 'Block', body: 'Reject any request that contains personal data with 403 pii_blocked.' },
  { value: 'ALLOW', title: 'Allow', body: 'Send prompts unchanged. Use only for providers you fully trust.' },
]

const piiLabels: Record<PiiType, string> = {
  EMAIL: 'Email',
  AADHAAR: 'Aadhaar',
  PAN: 'PAN',
  CARD: 'Card number',
  UPI: 'UPI ID',
  IFSC: 'IFSC',
  PHONE: 'Phone',
}

const defaults: PolicyInput = {
  name: '',
  piiMode: 'REDACT',
  piiTypes: [...PiiTypes],
  cacheEnabled: true,
  semanticCacheEnabled: true,
  similarityThreshold: 0.9,
  cacheTtlSeconds: 86_400,
  allowedModels: [],
  rpmLimit: 60,
  tpmLimit: 100_000,
  storeContent: false,
}

export function PoliciesPage() {
  const me = useMe()
  const canWrite = me.data?.canWrite ?? false
  const qc = useQueryClient()
  const policies = useQuery({ queryKey: ['policies'], queryFn: () => api.get('/api/v1/policies', z.array(PolicySchema)) })
  const audit = useQuery({ queryKey: ['audit-events'], queryFn: () => api.get('/api/v1/audit-events', z.array(AuditEventSchema)) })
  const [editing, setEditing] = useState<{ id: string | null; input: PolicyInput } | null>(null)
  const [purgeOpen, setPurgeOpen] = useState(false)

  const purge = useMutation({
    mutationFn: () => api.delete('/api/v1/cache', z.object({ purged: z.number() })),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['audit-events'] })
    },
  })

  return (
    <div>
      <PageHeader
        title="Policies"
        description="A policy decides how the gateway treats a key's traffic: personal data, caching, models and rate limits."
        action={
          canWrite && (
            <div className="flex gap-2">
              <Button variant="secondary" onClick={() => setPurgeOpen(true)}>
                <Trash2 className="size-4" aria-hidden /> Purge cache
              </Button>
              <Button onClick={() => setEditing({ id: null, input: defaults })}>
                <Plus className="size-4" aria-hidden /> New policy
              </Button>
            </div>
          )
        }
      />
      {purge.isSuccess && (
        <p role="status" className="mb-4 rounded-lg bg-emerald-50 px-3 py-2 text-sm text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300">
          Purged {purge.data.purged} cache entries.
        </p>
      )}

      <div className="grid gap-6 lg:grid-cols-3">
        <div className="space-y-4 lg:col-span-2">
          {policies.isPending ? (
            <Skeleton className="h-40" />
          ) : policies.isError ? (
            <Card>
              <ErrorState error={policies.error} onRetry={() => void policies.refetch()} />
            </Card>
          ) : policies.data.length === 0 ? (
            <Card>
              <EmptyState title="No policies" />
            </Card>
          ) : (
            policies.data.map((p) => (
              <Card key={p.id} className="p-5">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="flex items-center gap-2">
                    <ShieldHalf className="size-4 text-brand-600" aria-hidden />
                    <h2 className="font-semibold">{p.name}</h2>
                    <Badge tone={p.piiMode === 'REDACT' ? 'green' : p.piiMode === 'BLOCK' ? 'amber' : 'red'}>PII: {p.piiMode.toLowerCase()}</Badge>
                  </div>
                  {canWrite && (
                    <Button
                      variant="secondary"
                      size="sm"
                      onClick={() => {
                        const { id, tenantId: _tenantId, ...input } = p
                        setEditing({ id, input })
                      }}
                    >
                      Edit
                    </Button>
                  )}
                </div>
                <dl className="mt-4 grid grid-cols-2 gap-x-6 gap-y-3 text-sm sm:grid-cols-3">
                  <Fact label="PII types">{p.piiTypes.length === PiiTypes.length ? 'All' : p.piiTypes.map((t) => piiLabels[t]).join(', ') || 'None'}</Fact>
                  <Fact label="Cache">{p.cacheEnabled ? (p.semanticCacheEnabled ? 'Exact + semantic' : 'Exact only') : 'Off'}</Fact>
                  <Fact label="Similarity threshold">{p.similarityThreshold.toFixed(2)}</Fact>
                  <Fact label="Cache TTL">{formatTtl(p.cacheTtlSeconds)}</Fact>
                  <Fact label="Rate limits">
                    {p.rpmLimit.toLocaleString('en-IN')} req/min · {p.tpmLimit.toLocaleString('en-IN')} tok/min
                  </Fact>
                  <Fact label="Models">{p.allowedModels.length ? p.allowedModels.join(', ') : 'All'}</Fact>
                  <Fact label="Store redacted content">{p.storeContent ? 'Yes' : 'No'}</Fact>
                </dl>
              </Card>
            ))
          )}
        </div>

        <Card className="h-fit">
          <CardHeader title={<span className="flex items-center gap-2"><History className="size-4" aria-hidden /> Audit trail</span>} description="Every administrative change, newest first." />
          {audit.isPending ? (
            <div className="p-5">
              <Skeleton className="h-24" />
            </div>
          ) : audit.isError ? (
            <ErrorState error={audit.error} />
          ) : audit.data.length === 0 ? (
            <EmptyState title="No changes yet" />
          ) : (
            <ul className="max-h-[32rem] divide-y divide-slate-100 overflow-y-auto dark:divide-slate-800">
              {audit.data.map((e) => (
                <li key={e.id} className="px-5 py-3 text-sm">
                  <div className="flex justify-between gap-2">
                    <span className="font-mono text-xs font-medium">{e.action}</span>
                    <span className="shrink-0 text-xs text-slate-500">{relativeTime(e.createdAt)}</span>
                  </div>
                  {e.details !== '{}' && <p className="mt-1 truncate font-mono text-xs text-slate-500" title={e.details}>{e.details}</p>}
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>

      {editing && <PolicyDialog id={editing.id} initial={editing.input} onClose={() => setEditing(null)} />}
      <Dialog
        open={purgeOpen}
        onClose={() => setPurgeOpen(false)}
        title="Purge the response cache?"
        description="All cached answers for this tenant are deleted. The next requests go to the provider again."
        footer={
          <>
            <Button variant="ghost" onClick={() => setPurgeOpen(false)}>
              Cancel
            </Button>
            <Button variant="danger" loading={purge.isPending} onClick={() => purge.mutate(undefined, { onSettled: () => setPurgeOpen(false) })}>
              Purge cache
            </Button>
          </>
        }
      >
        {purge.isError && <p role="alert" className="text-sm text-rose-600">{purge.error.message}</p>}
      </Dialog>
    </div>
  )
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt className="text-xs text-slate-500">{label}</dt>
      <dd className="mt-0.5">{children}</dd>
    </div>
  )
}

function formatTtl(seconds: number): string {
  if (seconds % 86_400 === 0) return `${seconds / 86_400} day${seconds === 86_400 ? '' : 's'}`
  if (seconds % 3600 === 0) return `${seconds / 3600} h`
  return `${Math.round(seconds / 60)} min`
}

function PolicyDialog({ id, initial, onClose }: { id: string | null; initial: PolicyInput; onClose: () => void }) {
  const qc = useQueryClient()
  const [form, setForm] = useState<PolicyInput>(initial)
  const models = useQuery({ queryKey: ['demo-models'], queryFn: () => api.get('/api/v1/demo/models', z.array(DemoModelSchema)) })
  const set = <K extends keyof PolicyInput>(key: K, value: PolicyInput[K]) => setForm((f) => ({ ...f, [key]: value }))

  const save = useMutation({
    mutationFn: () => (id ? api.put(`/api/v1/policies/${id}`, PolicySchema, form) : api.post('/api/v1/policies', PolicySchema, form)),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['policies'] })
      void qc.invalidateQueries({ queryKey: ['audit-events'] })
      onClose()
    },
  })

  const valid = form.name.trim().length > 0 && form.rpmLimit >= 1 && form.tpmLimit >= 100 && form.cacheTtlSeconds >= 60

  function submit(e: FormEvent) {
    e.preventDefault()
    if (valid) save.mutate()
  }

  return (
    <Dialog
      open
      onClose={onClose}
      title={id ? `Edit policy “${initial.name}”` : 'New policy'}
      description="Changes apply to every key using this policy within seconds."
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" form="policy-form" loading={save.isPending} disabled={!valid}>
            Save policy
          </Button>
        </>
      }
    >
      <form id="policy-form" onSubmit={submit} className="max-h-[65vh] space-y-5 overflow-y-auto pr-1">
        <div className="space-y-1.5">
          <Label htmlFor="policy-name">Name</Label>
          <Input id="policy-name" maxLength={60} value={form.name} onChange={(e) => set('name', e.target.value)} />
        </div>

        <fieldset className="space-y-2">
          <legend className="text-sm font-medium">Personal data</legend>
          <div className="grid gap-2">
            {piiModes.map((m) => (
              <label
                key={m.value}
                className={cn(
                  'flex cursor-pointer gap-3 rounded-lg border p-3 text-sm',
                  form.piiMode === m.value ? 'border-brand-500 bg-brand-50 dark:bg-brand-900/30' : 'border-slate-200 dark:border-slate-700',
                )}
              >
                <input type="radio" name="piiMode" className="mt-0.5 accent-brand-600" checked={form.piiMode === m.value} onChange={() => set('piiMode', m.value)} />
                <span>
                  <span className="font-medium">{m.title}</span>
                  <span className="block text-slate-500">{m.body}</span>
                </span>
              </label>
            ))}
          </div>
          <div className="flex flex-wrap gap-x-4 gap-y-2 pt-1">
            {PiiTypes.map((t) => (
              <label key={t} className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  className="accent-brand-600"
                  checked={form.piiTypes.includes(t)}
                  onChange={(e) => set('piiTypes', e.target.checked ? [...form.piiTypes, t] : form.piiTypes.filter((x) => x !== t))}
                />
                {piiLabels[t]}
              </label>
            ))}
          </div>
        </fieldset>

        <fieldset className="space-y-3">
          <legend className="text-sm font-medium">Caching</legend>
          <ToggleRow label="Cache responses" checked={form.cacheEnabled} onChange={(v) => set('cacheEnabled', v)} />
          <ToggleRow
            label="Semantic cache (similar wording, identical details)"
            checked={form.semanticCacheEnabled}
            disabled={!form.cacheEnabled}
            onChange={(v) => set('semanticCacheEnabled', v)}
          />
          <div className="space-y-1.5">
            <Label htmlFor="policy-threshold" hint="Higher is stricter. The entity guard applies on top of this.">
              Similarity threshold: <span className="tabular-nums">{form.similarityThreshold.toFixed(2)}</span>
            </Label>
            <input
              id="policy-threshold"
              type="range"
              min={0.5}
              max={1}
              step={0.01}
              className="w-full accent-brand-600"
              value={form.similarityThreshold}
              onChange={(e) => set('similarityThreshold', Number(e.target.value))}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="policy-ttl" hint="60 seconds to 30 days">Cache TTL (seconds)</Label>
            <Input id="policy-ttl" type="number" min={60} max={2_592_000} value={form.cacheTtlSeconds} onChange={(e) => set('cacheTtlSeconds', Number(e.target.value))} />
          </div>
        </fieldset>

        <fieldset className="space-y-3">
          <legend className="text-sm font-medium">Limits and models</legend>
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="policy-rpm">Requests per minute</Label>
              <Input id="policy-rpm" type="number" min={1} value={form.rpmLimit} onChange={(e) => set('rpmLimit', Number(e.target.value))} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="policy-tpm">Tokens per minute</Label>
              <Input id="policy-tpm" type="number" min={100} value={form.tpmLimit} onChange={(e) => set('tpmLimit', Number(e.target.value))} />
            </div>
          </div>
          <div>
            <p className="text-sm font-medium">Allowed models <span className="font-normal text-slate-500">(none selected = all)</span></p>
            <div className="mt-2 flex flex-wrap gap-x-4 gap-y-2">
              {(models.data ?? []).map((m) => (
                <label key={m.id} className="flex items-center gap-2 font-mono text-sm">
                  <input
                    type="checkbox"
                    className="accent-brand-600"
                    checked={form.allowedModels.includes(m.id)}
                    onChange={(e) =>
                      set('allowedModels', e.target.checked ? [...form.allowedModels, m.id] : form.allowedModels.filter((x) => x !== m.id))
                    }
                  />
                  {m.id}
                </label>
              ))}
            </div>
          </div>
          <ToggleRow
            label="Store redacted prompts and responses in the request log"
            checked={form.storeContent}
            onChange={(v) => set('storeContent', v)}
          />
        </fieldset>
        {save.isError && (
          <p role="alert" className="text-sm text-rose-600">
            {save.error.message}
          </p>
        )}
      </form>
    </Dialog>
  )
}

function ToggleRow({ label, checked, onChange, disabled }: { label: string; checked: boolean; onChange: (v: boolean) => void; disabled?: boolean }) {
  return (
    <div className="flex items-center justify-between gap-4 text-sm">
      <span className={cn(disabled && 'text-slate-400')}>{label}</span>
      <Toggle label={label} checked={checked} onChange={onChange} disabled={disabled} />
    </div>
  )
}
