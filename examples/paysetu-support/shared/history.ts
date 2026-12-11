// Shared by the browser app and the chat server.
import type { ChatMessage } from './types.ts'

/** The most messages sent to the AI per turn: the latest question plus recent context. */
export const MAX_HISTORY = 20

/**
 * Keeps the latest MAX_HISTORY messages and drops leading assistant replies, so the context the
 * AI sees always starts with a customer question. Long chats keep working; only old turns fall off.
 */
export function recentHistory<T extends ChatMessage>(messages: readonly T[]): T[] {
  const recent = messages.slice(-MAX_HISTORY)
  const firstUser = recent.findIndex((m) => m.role === 'user')
  return firstUser === -1 ? [] : recent.slice(firstUser)
}
