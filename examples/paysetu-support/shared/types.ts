// Shared by the browser app and the chat server.

/** What Prahari did for one message, read from its x-prahari-* response headers. */
export interface GatewayMeta {
  requestId: string | null
  cache: string | null
  similarity: number | null
  provider: string | null
  redactions: number
  redactionTypes: Record<string, number>
  costInr: number | null
  fallbacks: number
  latencyMs: number
  dashboardUrl: string | null
  /** The customer's message exactly as the AI provider received it, after masking. */
  sentToAi?: string | null
  /** True when Prahari shortened {@link sentToAi} to keep its header small. */
  sentToAiTruncated?: boolean
}

export type ChatResponse =
  | { ok: true; reply: string; meta: GatewayMeta }
  | { ok: false; error: string; code: string | null; meta: GatewayMeta | null }

export interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
}
