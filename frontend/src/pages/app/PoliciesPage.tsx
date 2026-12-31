import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { CheckCircle2, History, Pencil, Plus, ShieldHalf, Trash2 } from 'lucide-react'
import { useState, type CSSProperties, type FormEvent, type ReactNode } from 'react'
import { z } from 'zod'
import { useMe } from '@/auth/useAuth'
import { Dialog } from '@/components/Dialog'
import { Button } from '@/components/ui/button'
import { Badge, Card, CardHeader, EmptyState, ErrorState, Input, Label, PageHeader, Skeleton, Textarea, Toggle } from '@/components/ui/primitives'
import { useToast } from '@/components/ui/use-toast'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { relativeTime } from '@/lib/format'
import { AuditEventSchema, DemoModelSchema, PiiStatusSchema, PiiTypes, PolicySchema, StandardPiiTypes, type PiiStatus, type Policy } from '@/lib/schemas'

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
  ACCOUNT: 'Bank account',
  ADDRESS: 'Postal address',
  CUSTOM: 'Deny-list terms',
  SECRET: 'Passwords and keys',
  PERSON: 'Person names',
}

/** Why PERSON can or cannot be chosen, by the server's name-model status. */
const namesHint: Record<PiiStatus['names'], string> = {
  OFF: 'Person names are off on this server. The operator turns them on with PRAHARI_PII_NAMES_ENABLED=true.',
  LOADING: 'The name model is still loading. Until it is ready, requests that need names get a 503.',
  READY: 'Names are found by a small AI model on this server. On a small server it adds about 0.4 s to each new message.',
  FAILED: 'The name model failed to load on this server. Check the server log.',
}

/** "All", all but the opt-in types that are off, or the chosen types, for a policy card. */
function piiSummary(types: readonly PiiType[]): ReactNode {
  if (types.length === PiiTypes.length) return 'All'
  if (types.length === 0) return 'None'
  if (StandardPiiTypes.every((t) => types.includes(t))) {
    const off = [!types.includes('SECRET') && 'passwords and keys', !types.includes('PERSON') && 'names'].filter(Boolean)
    return `All except ${off.join(', ')}`
  }
  return (
    <span className="flex flex-wrap gap-1">
      {types.map((t) => (
        <Badge key={t} tone="violet">{piiLabels[t]}</Badge>
      ))}
    </span>
  )
}

/** One term per line or comma; blanks and repeats dropped. */
function parseTerms(text: string): string[] {
  return [...new Set(text.split(/[\n,]/).map((t) => t.trim()).filter(Boolean))]
}

const defaults: PolicyInput = {
  name: '',
  piiMode: 'REDACT',
  piiTypes: [...StandardPiiTypes],
  cacheEnabled: true,
  semanticCacheEnabled: true,
  similarityThreshold: 0.9,
  cacheTtlSeconds: 86_400,
  allowedModels: [],
  rpmLimit: 60,
  tpmLimit: 100_000,
  storeContent: false,
  customTerms: [],
  outputRules: { bannedTerms: [], action: 'MASK', replacement: null },
}

const outputActions = [
  { value: 'MASK', title: 'Mask the phrase', body: 'Each banned phrase becomes [REMOVED]; the rest of the answer is kept.' },
  { value: 'REPLACE', title: 'Replace the answer', body: 'The whole answer becomes your safe reply. A streamed answer stops at the phrase.' },
] as const

export function PoliciesPage() {
  const me = useMe()
  const canWrite = me.data?.canWrite ?? false
  const qc = useQueryClient()
  const policies = useQuery({ queryKey: ['policies'], queryFn: () => api.get('/api/v1/policies', z.array(PolicySchema)) })
  const audit = useQuery({ queryKey: ['audit-events'], queryFn: () => api.get('/api/v1/audit-events', z.array(AuditEventSchema)) })
  const [editing, setEditing] = useState<{ id: string | null; input: PolicyInput } | null>(null)
  const [purgeOpen, setPurgeOpen] = useState(false)
  const { toast } = useToast()

  const purge = useMutation({
    mutationFn: () => api.delete('/api/v1/cache', z.object({ purged: z.number() })),
    onSuccess: (r) => {
      void qc.invalidateQueries({ queryKey: ['audit-events'] })
      toast({ title: 'Cache purged', description: `${r.purged} entries removed.`, tone: 'success' })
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
              <Button variant="secondary" onClick={() => {
                purge.reset()
                setPurgeOpen(true)
              }}>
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
        <p role="status" className="mb-4 flex animate-in items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-sm text-emerald-800 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-300">
          <CheckCircle2 className="size-4 shrink-0" aria-hidden />
          Purged {purge.data.purged} cache entries.
        </p>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <div className="space-y-4 lg:col-span-2">
          {policies.isPending ? (
            <Skeleton className="h-44 rounded-xl" />
          ) : policies.isError ? (
            <Card>
              <ErrorState error={policies.error} onRetry={() => void policies.refetch()} />
            </Card>
          ) : policies.data.length === 0 ? (
            <Card>
              <EmptyState icon={ShieldHalf} title="No policies" />
            </Card>
          ) : (
            policies.data.map((p, i) => (
              <Card key={p.id} interactive className="animate-in p-5" style={{ '--i': i } as CSSProperties}>
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="flex items-center gap-3">
                    <span className="grid size-9 place-items-center rounded-lg bg-brand-50 text-brand-600 ring-1 ring-inset ring-brand-500/20 dark:bg-brand-500/10 dark:text-brand-400" aria-hidden>
                      <ShieldHalf className="size-4.5" />
                    </span>
                    <h2 className="font-semibold">{p.name}</h2>
                    <Badge dot tone={p.piiMode === 'REDACT' ? 'green' : p.piiMode === 'BLOCK' ? 'amber' : 'red'}>PII: {p.piiMode.toLowerCase()}</Badge>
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
                      <Pencil className="size-3.5" aria-hidden /> Edit
                    </Button>
                  )}
                </div>
                <dl className="mt-5 grid grid-cols-2 gap-x-6 gap-y-4 border-t border-zinc-100 pt-4 text-sm sm:grid-cols-3 dark:border-zinc-800">
                  <Fact label="PII types">{piiSummary(p.piiTypes)}</Fact>
                  <Fact label="Cache">{p.cacheEnabled ? (p.semanticCacheEnabled ? 'Exact + semantic' : 'Exact only') : 'Off'}</Fact>
                  <Fact label="Similarity threshold">{p.similarityThreshold.toFixed(2)}</Fact>
                  <Fact label="Cache TTL">{formatTtl(p.cacheTtlSeconds)}</Fact>
                  <Fact label="Rate limits">
                    {p.rpmLimit.toLocaleString('en-IN')} req/min · {p.tpmLimit.toLocaleString('en-IN')} tok/min
                  </Fact>
                  <Fact label="Models">{p.allowedModels.length ? p.allowedModels.join(', ') : 'All'}</Fact>
                  <Fact label="Store redacted content">{p.storeContent ? 'Yes' : 'No'}</Fact>
                  <Fact label="Output guard">
                    {p.outputRules.bannedTerms.length
                      ? `${p.outputRules.bannedTerms.length} phrase${p.outputRules.bannedTerms.length === 1 ? '' : 's'} · ${p.outputRules.action === 'MASK' ? 'mask' : 'replace'}`
                      : 'Off'}
                  </Fact>
                </dl>
              </Card>
            ))
          )}
        </div>

        <Card className="h-fit animate-in lg:sticky lg:top-6" style={{ '--i': 2 } as CSSProperties}>
          <CardHeader title={<span className="flex items-center gap-2"><History className="size-4" aria-hidden /> Audit trail</span>} description="Every administrative change, newest first." />
          {audit.isPending ? (
            <div className="p-5">
              <Skeleton className="h-24" />
            </div>
          ) : audit.isError ? (
            <ErrorState error={audit.error} />
          ) : audit.data.length === 0 ? (
            <EmptyState icon={History} title="No changes yet" />
          ) : (
            <ol className="max-h-[32rem] overflow-y-auto px-5 py-4">
              {audit.data.map((e, i) => (
                <li key={e.id} className="relative pb-4 pl-6 text-sm last:pb-0">
                  {i < audit.data.length - 1 && <span className="absolute top-3 bottom-0 left-[5px] w-px bg-zinc-200 dark:bg-zinc-800" aria-hidden />}
                  <span
                    className={cn(
                      'absolute top-1.5 left-0 size-[11px] rounded-full border-2 bg-white dark:bg-zinc-900',
                      e.action.includes('revoke') || e.action.includes('purge') || e.action.includes('delete')
                        ? 'border-rose-400'
                        : e.action.includes('created')
                          ? 'border-brand-500'
                          : 'border-sky-400',
                    )}
                    aria-hidden
                  />
                  <div className="flex justify-between gap-2">
                    <span className="font-mono text-xs font-medium">{e.action}</span>
                    <span className="shrink-0 text-xs text-zinc-500">{relativeTime(e.createdAt)}</span>
                  </div>
                  {e.details !== '{}' && <p className="mt-1 truncate font-mono text-xs text-zinc-500" title={e.details}>{e.details}</p>}
                </li>
              ))}
            </ol>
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
            <Button variant="danger" loading={purge.isPending} onClick={() => purge.mutate(undefined, { onSuccess: () => setPurgeOpen(false) })}>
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
      <dt className="text-xs text-zinc-500">{label}</dt>
      <dd className="mt-1 font-medium">{children}</dd>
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
  const { toast } = useToast()
  const [form, setForm] = useState<PolicyInput>(initial)
  const [termsText, setTermsText] = useState(initial.customTerms.join('\n'))
  const [bannedText, setBannedText] = useState(initial.outputRules.bannedTerms.join('\n'))
  const models = useQuery({ queryKey: ['demo-models'], queryFn: () => api.get('/api/v1/demo/models', z.array(DemoModelSchema)) })
  const piiStatus = useQuery({ queryKey: ['pii-status'], queryFn: () => api.get('/api/v1/pii/status', PiiStatusSchema) })
  const namesStatus = piiStatus.data?.names
  // A policy that already has PERSON can always drop it; adding it needs a model that is (or will be) ready.
  const namesSelectable = namesStatus === 'READY' || namesStatus === 'LOADING'
  // The server refuses PERSON when its model is off or broken; say so before the user saves.
  const namesBlocked = form.piiTypes.includes('PERSON') && namesStatus !== undefined && !namesSelectable
  const set = <K extends keyof PolicyInput>(key: K, value: PolicyInput[K]) => setForm((f) => ({ ...f, [key]: value }))

  const save = useMutation({
    mutationFn: () => (id ? api.put(`/api/v1/policies/${id}`, PolicySchema, form) : api.post('/api/v1/policies', PolicySchema, form)),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: ['policies'] })
      void qc.invalidateQueries({ queryKey: ['audit-events'] })
      toast({ title: id ? 'Policy saved' : 'Policy created', description: form.name.trim(), tone: 'success' })
      onClose()
    },
  })

  const termsValid = form.customTerms.length <= 100 && form.customTerms.every((t) => t.length >= 2 && t.length <= 64)
  const out = form.outputRules
  const setOut = (patch: Partial<PolicyInput['outputRules']>) => set('outputRules', { ...out, ...patch })
  const bannedValid = out.bannedTerms.length <= 50 && out.bannedTerms.every((t) => t.length >= 2 && t.length <= 80)
  const replacementValid = (out.replacement ?? '').length <= 500
  const valid =
    form.name.trim().length > 0 && form.rpmLimit >= 1 && form.tpmLimit >= 100 && form.cacheTtlSeconds >= 60 && termsValid && bannedValid && replacementValid && !namesBlocked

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
      <form id="policy-form" onSubmit={submit} className="space-y-6">
        <div className="space-y-1.5">
          <Label htmlFor="policy-name">Name</Label>
          <Input id="policy-name" maxLength={60} value={form.name} onChange={(e) => set('name', e.target.value)} />
        </div>

        <fieldset className="space-y-2">
          <legend className="mb-1 text-xs font-semibold uppercase tracking-wider text-zinc-500">Personal data</legend>
          <div className="grid gap-2">
            {piiModes.map((m) => (
              <label
                key={m.value}
                className={cn(
                  'flex cursor-pointer gap-3 rounded-xl border p-3 text-sm transition-all',
                  form.piiMode === m.value
                    ? 'border-brand-500 bg-brand-50/70 ring-4 ring-brand-500/10 dark:bg-brand-500/10'
                    : 'border-zinc-200 hover:border-zinc-300 hover:bg-zinc-50 dark:border-zinc-700 dark:hover:border-zinc-600 dark:hover:bg-zinc-800/50',
                )}
              >
                <input type="radio" name="piiMode" className="mt-0.5 accent-brand-600" checked={form.piiMode === m.value} onChange={() => set('piiMode', m.value)} />
                <span>
                  <span className="font-medium">{m.title}</span>
                  <span className="block text-zinc-500">{m.body}</span>
                </span>
              </label>
            ))}
          </div>
          <div className="flex flex-wrap gap-2 pt-1">
            {PiiTypes.map((t) => {
              const checked = form.piiTypes.includes(t)
              const disabled = t === 'PERSON' && !checked && !namesSelectable
              return (
                <label
                  key={t}
                  className={cn(
                    'flex items-center gap-1.5 rounded-full border px-3 py-1 text-sm transition-colors select-none has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2 has-[:focus-visible]:outline-brand-500',
                    disabled ? 'cursor-not-allowed opacity-50' : 'cursor-pointer',
                    checked
                      ? 'border-violet-300 bg-violet-50 text-violet-800 dark:border-violet-500/40 dark:bg-violet-500/10 dark:text-violet-200'
                      : 'border-zinc-200 text-zinc-500 hover:border-zinc-300 dark:border-zinc-700 dark:hover:border-zinc-600',
                  )}
                >
                  <input
                    type="checkbox"
                    className="sr-only"
                    checked={checked}
                    disabled={disabled}
                    aria-describedby={t === 'PERSON' && namesStatus ? 'policy-names-hint' : undefined}
                    onChange={(e) => set('piiTypes', e.target.checked ? [...form.piiTypes, t] : form.piiTypes.filter((x) => x !== t))}
                  />
                  {checked && <CheckCircle2 className="size-3.5" aria-hidden />}
                  {piiLabels[t]}
                </label>
              )
            })}
          </div>
          {namesStatus && (
            <p id="policy-names-hint" className={cn('text-xs', namesBlocked || namesStatus === 'FAILED' ? 'text-amber-700 dark:text-amber-400' : 'text-zinc-500')}>
              {namesHint[namesStatus]}
              {namesBlocked && ' Remove Person names to save this policy.'}
            </p>
          )}
          {form.piiTypes.includes('CUSTOM') && (
            <div className="space-y-1.5 pt-2">
              <Label
                htmlFor="policy-terms"
                hint="Words this policy always masks, such as a client or project name. One per line or comma; whole words, any case."
              >
                Deny-list terms
              </Label>
              <Textarea
                id="policy-terms"
                rows={3}
                value={termsText}
                onChange={(e) => {
                  setTermsText(e.target.value)
                  set('customTerms', parseTerms(e.target.value))
                }}
                aria-invalid={!termsValid}
                placeholder={'Project Orion\nAcme Corp'}
              />
              {!termsValid && <p className="text-xs text-rose-600">Each term needs 2 to 64 characters, and a policy can have at most 100.</p>}
            </div>
          )}
        </fieldset>

        <fieldset className="space-y-3">
          <legend className="mb-1 text-xs font-semibold uppercase tracking-wider text-zinc-500">Output guard</legend>
          <div className="space-y-1.5">
            <Label
              htmlFor="policy-banned"
              hint="Phrases the model must never say to your users, such as a competitor or “guaranteed returns”. One per line or comma; whole words, any case."
            >
              Banned phrases in answers
            </Label>
            <Textarea
              id="policy-banned"
              rows={3}
              value={bannedText}
              onChange={(e) => {
                setBannedText(e.target.value)
                setOut({ bannedTerms: parseTerms(e.target.value) })
              }}
              aria-invalid={!bannedValid}
              placeholder={'guaranteed returns\nrisk-free'}
            />
            {!bannedValid && <p className="text-xs text-rose-600">Each phrase needs 2 to 80 characters, and a policy can have at most 50.</p>}
          </div>
          {out.bannedTerms.length > 0 && (
            <>
              <div className="grid gap-2 sm:grid-cols-2">
                {outputActions.map((a) => (
                  <label
                    key={a.value}
                    className={cn(
                      'flex cursor-pointer gap-3 rounded-xl border p-3 text-sm transition-all',
                      out.action === a.value
                        ? 'border-brand-500 bg-brand-50/70 ring-4 ring-brand-500/10 dark:bg-brand-500/10'
                        : 'border-zinc-200 hover:border-zinc-300 hover:bg-zinc-50 dark:border-zinc-700 dark:hover:border-zinc-600 dark:hover:bg-zinc-800/50',
                    )}
                  >
                    <input type="radio" name="outputAction" className="mt-0.5 accent-brand-600" checked={out.action === a.value} onChange={() => setOut({ action: a.value })} />
                    <span>
                      <span className="font-medium">{a.title}</span>
                      <span className="block text-zinc-500">{a.body}</span>
                    </span>
                  </label>
                ))}
              </div>
              {out.action === 'REPLACE' && (
                <div className="space-y-1.5">
                  <Label htmlFor="policy-replacement" hint="Leave empty for a short default. Up to 500 characters.">
                    Safe reply
                  </Label>
                  <Textarea
                    id="policy-replacement"
                    rows={2}
                    value={out.replacement ?? ''}
                    onChange={(e) => setOut({ replacement: e.target.value || null })}
                    aria-invalid={!replacementValid}
                    placeholder="I can't advise on that. Please speak to a licensed advisor."
                  />
                </div>
              )}
            </>
          )}
        </fieldset>

        <fieldset className="space-y-3">
          <legend className="mb-1 text-xs font-semibold uppercase tracking-wider text-zinc-500">Caching</legend>
          <ToggleRow label="Cache responses" checked={form.cacheEnabled} onChange={(v) => set('cacheEnabled', v)} />
          <ToggleRow
            label="Semantic cache (similar wording, identical details)"
            checked={form.semanticCacheEnabled}
            disabled={!form.cacheEnabled}
            onChange={(v) => set('semanticCacheEnabled', v)}
          />
          <div className="space-y-1.5">
            <Label htmlFor="policy-threshold" hint="Higher is stricter. The entity guard applies on top of this.">
              Similarity threshold{' '}
              <span className="ml-1 rounded-md bg-brand-50 px-1.5 py-0.5 font-mono text-xs tabular-nums text-brand-700 dark:bg-brand-500/10 dark:text-brand-300">
                {form.similarityThreshold.toFixed(2)}
              </span>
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
          <legend className="mb-1 text-xs font-semibold uppercase tracking-wider text-zinc-500">Limits and models</legend>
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
            <p className="text-sm font-medium">Allowed models <span className="font-normal text-zinc-500">(none selected = all)</span></p>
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
      <span className={cn(disabled && 'text-zinc-400')}>{label}</span>
      <Toggle label={label} checked={checked} onChange={onChange} disabled={disabled} />
    </div>
  )
}
