import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import { Eye, EyeOff, Loader2, RotateCcw, SendHorizontal } from 'lucide-react'
import type { ChatMessage, ChatResponse, GatewayMeta } from '../shared/types.ts'
import { Inspector, MetaStrip, type InspectorEntry } from './Inspector.tsx'

interface UiMessage extends ChatMessage {
  id: number
  meta?: GatewayMeta | null
  error?: boolean
}

/** Each suggestion shows off one thing Prahari does. */
const SUGGESTIONS: { label: string; hint: string; text: string }[] = [
  {
    label: 'Common question',
    hint: 'Ask it, then ask again in a new chat: the second answer comes from cache.',
    text: 'How do I reset my UPI PIN?',
  },
  {
    label: 'Personal details',
    hint: 'Aadhaar and PAN are masked before the AI sees them.',
    text: 'My Aadhaar is 2345 6789 0124 and PAN is ABCPE1234F. Why is my KYC still pending?',
  },
  {
    label: 'Same meaning',
    hint: 'Worded differently from the common question. Served from cache if the meaning matches.',
    text: 'What are the steps to reset my UPI PIN?',
  },
  {
    label: 'Amount ₹500',
    hint: 'Then try the ₹5,000 version in a new chat: the cache must not reuse this answer.',
    text: 'I was charged twice for ₹500 on my electricity bill. Will I get a refund?',
  },
  {
    label: 'Amount ₹5,000',
    hint: 'Nearly identical to the ₹500 question. Prahari refuses to reuse that answer.',
    text: 'I was charged twice for ₹5000 on my electricity bill. Will I get a refund?',
  },
]

let nextId = 1

export function App() {
  const [messages, setMessages] = useState<UiMessage[]>([])
  const [entries, setEntries] = useState<InspectorEntry[]>([])
  const [input, setInput] = useState('')
  const [pending, setPending] = useState(false)
  const [showInspector, setShowInspector] = useState(true)
  const listRef = useRef<HTMLDivElement>(null)
  const inputRef = useRef<HTMLTextAreaElement>(null)

  useEffect(() => {
    listRef.current?.scrollTo({ top: listRef.current.scrollHeight, behavior: 'smooth' })
  }, [messages, pending])

  async function send(text: string) {
    const content = text.trim()
    if (!content || pending) return
    const userMessage: UiMessage = { id: nextId++, role: 'user', content }
    // Earlier error bubbles are UI only; they are not part of the conversation.
    const history = [...messages.filter((m) => !m.error), userMessage]
    setMessages((m) => [...m, userMessage])
    setInput('')
    setPending(true)
    try {
      const res = await fetch('/api/chat', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ messages: history.map(({ role, content: c }) => ({ role, content: c })) }),
      })
      const body = (await res.json()) as ChatResponse
      const reply: UiMessage = body.ok
        ? { id: nextId++, role: 'assistant', content: body.reply, meta: body.meta }
        : { id: nextId++, role: 'assistant', content: body.error, meta: body.meta, error: true }
      setMessages((m) => [...m, reply])
      if (body.meta) {
        setEntries((e) => [{ id: reply.id, question: content, meta: body.meta!, error: body.ok ? null : body.error }, ...e])
      }
    } catch {
      setMessages((m) => [
        ...m,
        { id: nextId++, role: 'assistant', content: 'Could not reach PaySetu support. Check your connection.', error: true },
      ])
    } finally {
      setPending(false)
      inputRef.current?.focus()
    }
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault()
    void send(input)
  }

  function onKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault()
      void send(input)
    }
  }

  function newChat() {
    setMessages([])
    setInput('')
    inputRef.current?.focus()
  }

  return (
    <div className="flex h-full flex-col">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-7xl items-center justify-between gap-4 px-4 py-3">
          <div className="flex items-center gap-3">
            <img src="/favicon.svg" alt="" className="size-8" />
            <div>
              <p className="font-semibold leading-tight">PaySetu Support</p>
              <p className="text-xs text-slate-500">Fictional payments app · example Prahari integration</p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={newChat}
              className="inline-flex items-center gap-1.5 rounded-lg border border-slate-200 px-3 py-1.5 text-sm hover:bg-slate-50"
            >
              <RotateCcw className="size-4" aria-hidden /> New chat
            </button>
            <button
              type="button"
              onClick={() => setShowInspector((v) => !v)}
              aria-pressed={showInspector}
              className="inline-flex items-center gap-1.5 rounded-lg bg-guard-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-guard-500"
            >
              {showInspector ? <EyeOff className="size-4" aria-hidden /> : <Eye className="size-4" aria-hidden />}
              {showInspector ? 'Hide' : 'Show'} what Prahari did
            </button>
          </div>
        </div>
      </header>

      <main className={`mx-auto grid min-h-0 w-full max-w-7xl flex-1 gap-4 p-4 ${showInspector ? 'lg:grid-cols-[1fr_26rem]' : ''}`}>
        <section aria-label="Chat with PaySetu support" className="flex min-h-0 flex-col rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div ref={listRef} className="flex-1 space-y-4 overflow-y-auto p-4" aria-live="polite">
            {messages.length === 0 && <Welcome onPick={(t) => void send(t)} />}
            {messages.map((m) => (
              <div key={m.id} className={m.role === 'user' ? 'flex justify-end' : 'flex justify-start'}>
                <div className="max-w-[85%]">
                  <div
                    className={
                      m.role === 'user'
                        ? 'rounded-2xl rounded-br-sm bg-brand-600 px-4 py-2.5 text-white'
                        : m.error
                          ? 'rounded-2xl rounded-bl-sm border border-amber-200 bg-amber-50 px-4 py-2.5 text-amber-900'
                          : 'rounded-2xl rounded-bl-sm bg-slate-100 px-4 py-2.5'
                    }
                  >
                    <p className="whitespace-pre-wrap text-sm leading-relaxed">{m.content}</p>
                  </div>
                  {showInspector && m.meta && <MetaStrip meta={m.meta} />}
                </div>
              </div>
            ))}
            {pending && (
              <div className="flex items-center gap-2 text-sm text-slate-500">
                <Loader2 className="size-4 animate-spin" aria-hidden /> PaySetu assistant is typing…
              </div>
            )}
          </div>

          {messages.length > 0 && (
            <div className="flex gap-2 overflow-x-auto border-t border-slate-100 px-4 py-2">
              {SUGGESTIONS.map((s) => (
                <button
                  key={s.label}
                  type="button"
                  disabled={pending}
                  onClick={() => void send(s.text)}
                  title={s.hint}
                  className="shrink-0 rounded-full border border-slate-200 px-3 py-1 text-xs text-slate-600 hover:border-brand-500 hover:text-brand-700 disabled:opacity-50"
                >
                  {s.label}
                </button>
              ))}
            </div>
          )}

          <form onSubmit={onSubmit} className="flex items-end gap-2 border-t border-slate-200 p-3">
            <label htmlFor="message" className="sr-only">
              Your message
            </label>
            <textarea
              id="message"
              ref={inputRef}
              rows={1}
              maxLength={2000}
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={onKeyDown}
              placeholder="Ask about payments, refunds, KYC…"
              className="max-h-32 min-h-10 flex-1 resize-none rounded-xl border border-slate-200 px-3 py-2 text-sm outline-none focus:border-brand-500 focus:ring-2 focus:ring-brand-100"
            />
            <button
              type="submit"
              disabled={pending || !input.trim()}
              aria-label="Send"
              className="inline-flex size-10 items-center justify-center rounded-xl bg-brand-600 text-white hover:bg-brand-700 disabled:opacity-40"
            >
              <SendHorizontal className="size-4" aria-hidden />
            </button>
          </form>
        </section>

        {showInspector && <Inspector entries={entries} />}
      </main>

      <footer className="pb-3 text-center text-xs text-slate-500">
        PaySetu is a fictional company. Use made-up details only. Every AI call goes through{' '}
        <a className="underline" href="https://github.com/dev-jeeva1225/prahari-ai" target="_blank" rel="noreferrer">
          Prahari AI
        </a>
        .
      </footer>
    </div>
  )
}

function Welcome({ onPick }: { onPick: (text: string) => void }) {
  return (
    <div className="mx-auto max-w-xl py-6 text-center">
      <h1 className="text-xl font-semibold">Hi! How can we help with your payments today?</h1>
      <p className="mt-2 text-sm text-slate-600">
        This is what a customer sees. Turn on <strong>“what Prahari did”</strong> to see the gateway's work behind each answer.
      </p>
      <ul className="mt-6 grid gap-2 text-left sm:grid-cols-2">
        {SUGGESTIONS.map((s) => (
          <li key={s.label}>
            <button
              type="button"
              onClick={() => onPick(s.text)}
              className="h-full w-full rounded-xl border border-slate-200 p-3 text-left hover:border-brand-500 hover:bg-brand-50"
            >
              <span className="block text-xs font-medium uppercase tracking-wide text-brand-700">{s.label}</span>
              <span className="mt-1 block text-sm">{s.text}</span>
              <span className="mt-1 block text-xs text-slate-500">{s.hint}</span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  )
}
