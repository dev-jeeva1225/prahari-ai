import { describe, expect, it } from 'vitest'
import { archiveChat, MAX_PAST_CHATS, type PastChat, type UiMessage } from '../chatStorage.ts'

const msg = (id: number, content: string): UiMessage => ({ id, role: 'user', content, at: new Date(2026, 11, 11, 10, id) })

describe('archiveChat', () => {
  it('puts the chat on top and keeps at most 10', () => {
    let past: PastChat[] = []
    for (let i = 1; i <= MAX_PAST_CHATS + 2; i++) past = archiveChat(past, { id: `c${i}`, messages: [msg(i, `q${i}`)], entries: [] })
    expect(past).toHaveLength(MAX_PAST_CHATS)
    expect(past[0]!.id).toBe('c12')
    expect(past.at(-1)!.id).toBe('c3')
  })

  it('skips empty chats and replaces an older copy of the same chat', () => {
    const one = archiveChat([], { id: 'a', messages: [msg(1, 'q')], entries: [] })
    expect(archiveChat(one, { id: 'b', messages: [], entries: [] })).toEqual(one)
    const again = archiveChat(one, { id: 'a', messages: [msg(1, 'q'), msg(2, 'r')], entries: [] })
    expect(again).toHaveLength(1)
    expect(again[0]!.messages).toHaveLength(2)
  })
})
