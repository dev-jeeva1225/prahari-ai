import type { ChatMessage, GatewayMeta } from '../shared/types.ts'
import type { InspectorEntry } from './Inspector.tsx'

export interface UiMessage extends ChatMessage {
  id: number
  at: Date
  meta?: GatewayMeta | null
  error?: boolean
  /** Prahari refused this message for its personal data. Sending it again would block every later turn. */
  blocked?: boolean
}

export interface SavedChat {
  /** Missing in chats saved by older versions. */
  id?: string
  messages: UiMessage[]
  entries: InspectorEntry[]
}

/** A previous chat in the Chats list. */
export interface PastChat {
  id: string
  messages: UiMessage[]
  entries: InspectorEntry[]
  updatedAt: string
}

/** How many previous chats the Chats list keeps. */
export const MAX_PAST_CHATS = 10

/**
 * The open chat is kept in sessionStorage, so it survives a page refresh but is cleared when the
 * tab closes. Not localStorage: the transcript holds the customer's restored personal details,
 * which must not stay on a shared computer.
 */
const KEY = 'paysetu-chat-v1'
const PAST_KEY = 'paysetu-past-chats-v1'

const EMPTY: SavedChat = { messages: [], entries: [] }

/** Parses one stored chat; null when it is not a valid chat. */
function parseChat(value: unknown): SavedChat | null {
  if (!value || typeof value !== 'object') return null
  const parsed = value as { id?: unknown; messages?: unknown; entries?: unknown }
  if (!Array.isArray(parsed.messages) || !Array.isArray(parsed.entries)) return null
  const messages = (parsed.messages as (Omit<UiMessage, 'at'> & { at: string })[]).map((m) => ({ ...m, at: new Date(m.at) }))
  if (messages.some((m) => typeof m.id !== 'number' || typeof m.content !== 'string' || Number.isNaN(m.at.getTime()))) {
    return null
  }
  // The panel explains the open chat only: drop cards whose answer is no longer in it (older
  // versions kept them after New chat).
  const ids = new Set(messages.map((m) => m.id))
  const entries = (parsed.entries as InspectorEntry[]).filter((e) => ids.has(e.id))
  return { id: typeof parsed.id === 'string' ? parsed.id : undefined, messages, entries }
}

export function loadChat(): SavedChat {
  try {
    const raw = sessionStorage.getItem(KEY)
    if (!raw) return EMPTY
    return parseChat(JSON.parse(raw)) ?? EMPTY
  } catch {
    return EMPTY
  }
}

export function loadPastChats(): PastChat[] {
  try {
    const raw = sessionStorage.getItem(PAST_KEY)
    if (!raw) return []
    const list = JSON.parse(raw) as unknown
    if (!Array.isArray(list)) return []
    return list
      .map((item: { updatedAt?: unknown }) => {
        const chat = parseChat(item)
        return chat?.id && chat.messages.length > 0 && typeof item.updatedAt === 'string'
          ? { id: chat.id, messages: chat.messages, entries: chat.entries, updatedAt: item.updatedAt }
          : null
      })
      .filter((c): c is PastChat => c !== null)
      .slice(0, MAX_PAST_CHATS)
  } catch {
    return []
  }
}

export function savePastChats(chats: PastChat[]) {
  try {
    if (chats.length === 0) sessionStorage.removeItem(PAST_KEY)
    else sessionStorage.setItem(PAST_KEY, JSON.stringify(chats))
  } catch {
    // Storage full or blocked: the list still works for this page view.
  }
}

/** Puts a chat at the top of the list (empty chats are not kept), newest first, at most 10. */
export function archiveChat(past: PastChat[], chat: { id: string; messages: UiMessage[]; entries: InspectorEntry[] }): PastChat[] {
  const rest = past.filter((p) => p.id !== chat.id)
  if (chat.messages.length === 0) return rest
  const last = chat.messages[chat.messages.length - 1]!
  return [{ ...chat, updatedAt: last.at.toISOString() }, ...rest].slice(0, MAX_PAST_CHATS)
}

/** The chat's first question, for the Chats list. */
export function chatTitle(messages: UiMessage[]): string {
  return messages.find((m) => m.role === 'user')?.content ?? 'Untitled chat'
}

export function newChatId(): string {
  return globalThis.crypto?.randomUUID?.() ?? `chat-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

export function saveChat(chat: SavedChat) {
  try {
    if (chat.messages.length === 0 && chat.entries.length === 0) sessionStorage.removeItem(KEY)
    else sessionStorage.setItem(KEY, JSON.stringify(chat))
  } catch {
    // Storage full or blocked (private mode): the chat still works, it just is not kept.
  }
}

/** The next free message id, so ids stay unique across the open chat and the Chats list. */
export function nextIdAfter(...chats: SavedChat[]) {
  const ids = chats.flatMap((c) => [...c.messages.map((m) => m.id), ...c.entries.map((e) => e.id)])
  return ids.length === 0 ? 1 : Math.max(...ids) + 1
}
