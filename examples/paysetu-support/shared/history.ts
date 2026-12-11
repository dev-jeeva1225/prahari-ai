// Shared by the browser app and the chat server.
import type { ChatMessage } from './types.ts'

/** The most messages sent to the AI per turn: the latest question plus recent context. */
export const MAX_HISTORY = 20

/** The most characters of conversation sent to the AI per turn, which bounds the cost of one call. */
export const MAX_CONTEXT_CHARS = 12_000

/**
 * Keeps the latest turns within MAX_HISTORY messages and MAX_CONTEXT_CHARS characters, and drops
 * leading assistant replies, so the context the AI sees always starts with a customer question.
 * Long chats keep working; only old turns fall off. The latest message is always kept.
 */
export function recentHistory<T extends ChatMessage>(messages: readonly T[]): T[] {
  let start = Math.max(0, messages.length - MAX_HISTORY)
  let chars = 0
  for (let i = messages.length - 1; i >= start; i--) {
    chars += messages[i]!.content.length
    if (chars > MAX_CONTEXT_CHARS && i < messages.length - 1) {
      start = i + 1
      break
    }
  }
  const recent = messages.slice(start)
  const firstUser = recent.findIndex((m) => m.role === 'user')
  return firstUser === -1 ? [] : recent.slice(firstUser)
}
