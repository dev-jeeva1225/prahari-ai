import type { ChatMessage, GatewayMeta } from '../shared/types.ts'
import type { InspectorEntry } from './Inspector.tsx'

export interface UiMessage extends ChatMessage {
  id: number
  at: Date
  meta?: GatewayMeta | null
  error?: boolean
}

export interface SavedChat {
  messages: UiMessage[]
  entries: InspectorEntry[]
}

/**
 * The open chat is kept in sessionStorage, so it survives a page refresh but is cleared when the
 * tab closes. Not localStorage: the transcript holds the customer's restored personal details,
 * which must not stay on a shared computer.
 */
const KEY = 'paysetu-chat-v1'

const EMPTY: SavedChat = { messages: [], entries: [] }

export function loadChat(): SavedChat {
  try {
    const raw = sessionStorage.getItem(KEY)
    if (!raw) return EMPTY
    const parsed = JSON.parse(raw) as { messages?: unknown; entries?: unknown }
    if (!Array.isArray(parsed.messages) || !Array.isArray(parsed.entries)) return EMPTY
    const messages = (parsed.messages as (Omit<UiMessage, 'at'> & { at: string })[]).map((m) => ({ ...m, at: new Date(m.at) }))
    if (messages.some((m) => typeof m.id !== 'number' || typeof m.content !== 'string' || Number.isNaN(m.at.getTime()))) {
      return EMPTY
    }
    // The panel explains the open chat only: drop cards whose answer is no longer in it (older
    // versions kept them after New chat).
    const ids = new Set(messages.map((m) => m.id))
    const entries = (parsed.entries as InspectorEntry[]).filter((e) => ids.has(e.id))
    return { messages, entries }
  } catch {
    return EMPTY
  }
}

export function saveChat(chat: SavedChat) {
  try {
    if (chat.messages.length === 0 && chat.entries.length === 0) sessionStorage.removeItem(KEY)
    else sessionStorage.setItem(KEY, JSON.stringify(chat))
  } catch {
    // Storage full or blocked (private mode): the chat still works, it just is not kept.
  }
}

/** The next free message id, so ids stay unique after a restored chat. */
export function nextIdAfter(chat: SavedChat) {
  const ids = [...chat.messages.map((m) => m.id), ...chat.entries.map((e) => e.id)]
  return ids.length === 0 ? 1 : Math.max(...ids) + 1
}
