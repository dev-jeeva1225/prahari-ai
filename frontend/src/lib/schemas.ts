import { z } from 'zod'

/** Every API response is validated against these schemas, so a contract drift fails loudly. */

export const MeSchema = z.object({
  userId: z.string(),
  tenantId: z.string(),
  email: z.string(),
  role: z.enum(['OWNER', 'ADMIN', 'VIEWER']),
  canWrite: z.boolean(),
})
export type Me = z.infer<typeof MeSchema>

export const AuthOptionsSchema = z.object({ demoEnabled: z.boolean() })

export const AttemptSchema = z.object({
  provider: z.string(),
  model: z.string().nullable(),
  outcome: z.enum(['success', 'failed', 'skipped', 'rejected']),
  status: z.number(),
  reason: z.string().nullable(),
  latencyMs: z.number(),
})
export type Attempt = z.infer<typeof AttemptSchema>

export const CacheOutcomeSchema = z.enum(['exact', 'semantic', 'miss', 'guard_blocked', 'bypass'])
export type CacheOutcome = z.infer<typeof CacheOutcomeSchema>

export const RequestSummarySchema = z.object({
  id: z.string(),
  requestId: z.string(),
  modelAlias: z.string(),
  provider: z.string().nullable(),
  status: z.string(),
  httpStatus: z.number(),
  errorCode: z.string().nullable(),
  cacheOutcome: CacheOutcomeSchema,
  similarity: z.number().nullable(),
  promptTokens: z.number(),
  completionTokens: z.number(),
  costInr: z.number(),
  savedInr: z.number(),
  redactionCounts: z.record(z.string(), z.number()),
  attempts: z.number(),
  latencyMs: z.number(),
  streamed: z.boolean(),
  createdAt: z.string(),
})
export type RequestSummary = z.infer<typeof RequestSummarySchema>

export const RequestPageSchema = z.object({
  items: z.array(RequestSummarySchema),
  nextCursor: z.string().nullable(),
})

export const RequestDetailSchema = z.object({
  summary: RequestSummarySchema,
  model: z.string().nullable(),
  fallbackChain: z.array(AttemptSchema),
  stageTimings: z.record(z.string(), z.number()),
  promptRedacted: z.string().nullable(),
  responseRedacted: z.string().nullable(),
  apiKeyId: z.string().nullable(),
  /** What the output guard did to the answer: MASK or REPLACE, and how many banned phrases it found. */
  outputGuardAction: z.enum(['MASK', 'REPLACE']).nullable().default(null),
  outputGuardHits: z.number().default(0),
})
export type RequestDetail = z.infer<typeof RequestDetailSchema>

export const MetricsSummarySchema = z.object({
  requests: z.number(),
  errors: z.number(),
  cacheHits: z.number(),
  guardBlocked: z.number(),
  cacheHitRate: z.number(),
  costInr: z.number(),
  savedInr: z.number(),
  p50LatencyMs: z.number().nullable(),
  p95LatencyMs: z.number().nullable(),
  p95CacheHitMs: z.number().nullable(),
  p95ProviderMs: z.number().nullable(),
  redactions: z.number(),
  fallbacks: z.number(),
})
export type MetricsSummary = z.infer<typeof MetricsSummarySchema>

export const PointSchema = z.object({
  bucket: z.string(),
  requests: z.number(),
  errors: z.number(),
  cacheHits: z.number(),
  costInr: z.number(),
  savedInr: z.number(),
  p95LatencyMs: z.number().nullable(),
})
export type Point = z.infer<typeof PointSchema>

export const PeriodUsageSchema = z.object({
  periodType: z.enum(['DAY', 'MONTH']),
  periodStart: z.string(),
  limitInr: z.number(),
  spentInr: z.number(),
  reservedInr: z.number(),
})

export const KeySchema = z.object({
  id: z.string(),
  name: z.string(),
  prefix: z.string(),
  policyId: z.string(),
  status: z.enum(['ACTIVE', 'REVOKED']),
  lastUsedAt: z.string().nullable(),
  createdAt: z.string(),
  dailyLimitInr: z.number().nullable(),
  monthlyLimitInr: z.number().nullable(),
  usage: z.array(PeriodUsageSchema),
})
export type ApiKey = z.infer<typeof KeySchema>

export const CreatedKeySchema = z.object({ key: KeySchema, plaintext: z.string() })

export const PiiTypes = ['EMAIL', 'AADHAAR', 'PAN', 'CARD', 'UPI', 'IFSC', 'PHONE', 'ACCOUNT', 'ADDRESS', 'CUSTOM', 'SECRET', 'PERSON'] as const

/** What a new policy masks. SECRET and PERSON are opt-in; PERSON also needs the server's name model. */
export const StandardPiiTypes = PiiTypes.filter((t) => t !== 'SECRET' && t !== 'PERSON')

/** GET /api/v1/pii/status: whether this server can find person names. */
export const PiiStatusSchema = z.object({ names: z.enum(['OFF', 'LOADING', 'READY', 'FAILED']) })
export type PiiStatus = z.infer<typeof PiiStatusSchema>

export const PolicySchema = z.object({
  id: z.string(),
  tenantId: z.string(),
  name: z.string(),
  piiMode: z.enum(['REDACT', 'BLOCK', 'ALLOW']),
  piiTypes: z.array(z.enum(PiiTypes)),
  cacheEnabled: z.boolean(),
  semanticCacheEnabled: z.boolean(),
  similarityThreshold: z.number(),
  cacheTtlSeconds: z.number(),
  allowedModels: z.array(z.string()),
  rpmLimit: z.number(),
  tpmLimit: z.number(),
  storeContent: z.boolean(),
  /** Terms this policy always masks (type CUSTOM), such as a client or project name. */
  customTerms: z.array(z.string()).default([]),
  /** Phrases the model may not say to users: masked, or the whole reply replaced. */
  outputRules: z
    .object({
      bannedTerms: z.array(z.string()),
      action: z.enum(['MASK', 'REPLACE']),
      replacement: z.string().nullable(),
    })
    .default({ bannedTerms: [], action: 'MASK', replacement: null }),
})
export type Policy = z.infer<typeof PolicySchema>

export const AuditEventSchema = z.object({
  id: z.string(),
  actorUserId: z.string().nullable(),
  action: z.string(),
  targetType: z.string(),
  targetId: z.string().nullable(),
  details: z.string(),
  createdAt: z.string(),
})

export const DemoStepSchema = z.object({
  label: z.string(),
  prompt: z.string(),
  providerSaw: z.string().nullable(),
  providerReplied: z.string().nullable(),
  userSaw: z.string().nullable(),
  cacheOutcome: CacheOutcomeSchema,
  similarity: z.number().nullable(),
  comparedWith: z.string().nullable(),
  latencyMs: z.number(),
  provider: z.string().nullable(),
  attempts: z.array(AttemptSchema),
  redactions: z.record(z.string(), z.number()),
  costInr: z.string(),
  savedInr: z.string(),
  requestId: z.string(),
  note: z.string().nullable(),
})
export type DemoStep = z.infer<typeof DemoStepSchema>

export const DemoTraceSchema = z.object({
  scenario: z.string(),
  summary: z.string(),
  steps: z.array(DemoStepSchema),
})
export type DemoTrace = z.infer<typeof DemoTraceSchema>

export const DemoModelSchema = z.object({ id: z.string(), real: z.boolean() })

export const AskSourceSchema = z.object({
  number: z.number(),
  path: z.string(),
  title: z.string(),
  headings: z.array(z.string()),
  anchor: z.string(),
  excerpt: z.string(),
})
export type AskSource = z.infer<typeof AskSourceSchema>

export const AskReasonSchema = z.enum(['NOT_IN_DOCS', 'OFF_TOPIC', 'ANSWERS_OFF', 'QUOTA', 'UNCITED', 'UNAVAILABLE'])
export type AskReason = z.infer<typeof AskReasonSchema>

export const AskAnswerSchema = z.object({
  question: z.string(),
  answer: z.string().nullable(),
  cited: z.array(z.number()),
  reason: AskReasonSchema.nullable(),
  sources: z.array(AskSourceSchema),
  trace: z
    .object({ requestId: z.string(), cache: z.string().nullable(), provider: z.string().nullable(), latencyMs: z.number() })
    .nullable(),
})
export type AskAnswer = z.infer<typeof AskAnswerSchema>

export const AskSearchSchema = z.object({
  question: z.string(),
  sources: z.array(AskSourceSchema),
  onTopic: z.boolean(),
  byMeaning: z.boolean(),
})
export type AskSearch = z.infer<typeof AskSearchSchema>

export const AskStatusSchema = z.object({ chunks: z.number(), embedded: z.number(), answers: z.boolean() })
