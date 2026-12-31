import { useEffect, useLayoutEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react'
import {
  ArrowUp,
  Database,
  Eye,
  EyeOff,
  Lock,
  Menu,
  PanelRightClose,
  PanelRightOpen,
  ScanSearch,
  Sparkles,
} from 'lucide-react'
import { recentHistory } from '../shared/history.ts'
import type { ChatResponse } from '../shared/types.ts'
import { archiveChat, chatTitle, loadChat, loadPastChats, newChatId, nextIdAfter, saveChat, savePastChats, type PastChat, type UiMessage } from './chatStorage.ts'
import { ChatSidebar, type ChatSidebarProps } from './ChatSidebar.tsx'
import { Inspector, MetaStrip, type InspectorEntry, type PanelView } from './Inspector.tsx'
import { PaySetuMark } from './Brand.tsx'
import { ReplyText } from './ReplyText.tsx'
import { cn } from './cn.ts'
import { useTheme } from './theme.ts'

type SuggestionKind = 'cache' | 'privacy' | 'guard'

/** Each suggestion shows off one thing Prahari does. */
const SUGGESTIONS: { label: string; hint: string; text: string; kind: SuggestionKind }[] = [
  {
    label: 'Common question',
    hint: 'Ask it, then ask again in a new chat: the second answer comes from cache.',
    text: 'How do I reset my UPI PIN?',
    kind: 'cache',
  },
  {
    label: 'Personal details',
    hint: 'Aadhaar and PAN are masked before the AI sees them.',
    text: 'My Aadhaar is 2345 6789 0124 and PAN is ABCPE1234F. Why is my KYC still pending?',
    kind: 'privacy',
  },
  {
    label: 'Same meaning',
    hint: 'Worded differently from the common question. Served from cache if the meaning matches.',
    text: 'What are the steps to reset my UPI PIN?',
    kind: 'cache',
  },
  {
    label: 'Amount ₹500',
    hint: 'Then try the ₹5,000 version in a new chat: the cache must not reuse this answer.',
    text: 'I was charged twice for ₹500 on my electricity bill. Will I get a refund?',
    kind: 'guard',
  },
  {
    label: 'Amount ₹5,000',
    hint: 'Nearly identical to the ₹500 question. Prahari refuses to reuse that answer.',
    text: 'I was charged twice for ₹5000 on my electricity bill. Will I get a refund?',
    kind: 'guard',
  },
]

const KIND_STYLE: Record<SuggestionKind, { icon: typeof Database; tag: string; tile: string }> = {
  cache: {
    icon: Database,
    tag: 'Cache',
    tile: 'bg-emerald-50 text-emerald-600 dark:bg-emerald-500/10 dark:text-emerald-400',
  },
  privacy: {
    icon: Lock,
    tag: 'Privacy',
    tile: 'bg-guard-50 text-guard-600 dark:bg-guard-500/10 dark:text-guard-400',
  },
  guard: {
    icon: ScanSearch,
    tag: 'Safety',
    tile: 'bg-amber-50 text-amber-600 dark:bg-amber-500/10 dark:text-amber-400',
  },
}

const DESKTOP = '(min-width: 1024px)'
const isDesktop = () => typeof window !== 'undefined' && (window.matchMedia?.(DESKTOP).matches ?? true)

const timeFormat = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' })

let nextId = 1

const WAKING_UP = 'Our assistant is waking up. Please try again in a minute.'

/** The JSON reply, or a friendly error when the hosting platform answered instead (for example a timeout page). */
async function readReply(res: Response): Promise<ChatResponse> {
  try {
    return (await res.json()) as ChatResponse
  } catch {
    const error = res.status >= 500 ? WAKING_UP : 'Something went wrong. Please try again.'
    return { ok: false, error, code: null, meta: null }
  }
}

export function App() {
  const [saved] = useState(() => {
    const chat = loadChat()
    const past = loadPastChats()
    nextId = Math.max(nextId, nextIdAfter(chat, ...past))
    return { ...chat, id: chat.id ?? newChatId(), past }
  })
  const [chatId, setChatId] = useState(saved.id)
  const [pastChats, setPastChats] = useState<PastChat[]>(saved.past)
  const [messages, setMessages] = useState<UiMessage[]>(saved.messages)
  const [entries, setEntries] = useState<InspectorEntry[]>(saved.entries)
  const [input, setInput] = useState('')
  const [pending, setPending] = useState(false)
  const [showInspector, setShowInspector] = useState(true)
  const [sheetOpen, setSheetOpen] = useState(false)
  const [drawerOpen, setDrawerOpen] = useState(false)
  /** The answer shown in the panel: null = the newest. */
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [panelView, setPanelView] = useState<PanelView>('answer')
  const { theme, toggle } = useTheme()
  const listRef = useRef<HTMLDivElement>(null)
  const inputRef = useRef<HTMLTextAreaElement>(null)

  useEffect(() => {
    const list = listRef.current
    if (!list) return
    // The welcome screen starts at the top; only follow the conversation once it exists.
    if (messages.length === 0) list.scrollTo({ top: 0 })
    else list.scrollTo({ top: list.scrollHeight, behavior: 'smooth' })
  }, [messages, pending])

  useEffect(() => saveChat({ id: chatId, messages, entries }), [chatId, messages, entries])
  useEffect(() => savePastChats(pastChats), [pastChats])

  // Escape closes the chats drawer and the Prahari sheet on phones.
  useEffect(() => {
    if (!drawerOpen && !sheetOpen) return
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key !== 'Escape') return
      setDrawerOpen(false)
      setSheetOpen(false)
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [drawerOpen, sheetOpen])

  // Autosize the composer up to ~6 lines.
  useLayoutEffect(() => {
    const el = inputRef.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`
  }, [input])

  /**
   * Sends a message. `fresh` starts a new chat first: Prahari caches whole conversations, so a
   * demo question only matches an earlier answer when it is asked without the turns before it.
   */
  async function send(text: string, fresh = false) {
    const content = text.trim()
    if (!content || pending) return
    const userMessage: UiMessage = { id: nextId++, role: 'user', content, at: new Date() }
    const earlier = fresh ? [] : messages
    // Earlier error bubbles are UI only; they are not part of the conversation.
    // Only the latest turns are sent, so long chats keep working.
    const history = recentHistory([...earlier.filter((m) => !m.error && !m.blocked), userMessage])
    if (fresh) {
      archiveCurrent()
      setEntries([])
    }
    setSelectedId(null)
    setMessages([...earlier, userMessage])
    setInput('')
    setPending(true)
    try {
      const res = await fetch('/api/chat', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ messages: history.map(({ role, content: c }) => ({ role, content: c })) }),
      })
      const body = await readReply(res)
      const reply: UiMessage = body.ok
        ? { id: nextId++, role: 'assistant', content: body.reply, meta: body.meta, at: new Date() }
        : { id: nextId++, role: 'assistant', content: body.error, meta: body.meta, error: true, at: new Date() }
      const blocked = !body.ok && body.code === 'pii_blocked'
      setMessages((m) => [...(blocked ? m.map((x) => (x.id === userMessage.id ? { ...x, blocked } : x)) : m), reply])
      if (body.meta) {
        const entry: InspectorEntry = { id: reply.id, question: content, meta: body.meta, error: body.ok ? null : body.error, at: reply.at.toISOString() }
        setEntries((e) => [entry, ...e])
      }
    } catch {
      setMessages((m) => [
        ...m,
        { id: nextId++, role: 'assistant', content: 'Could not reach PaySetu support. Check your connection.', error: true, at: new Date() },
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
    // While an input method (Hindi, Tamil, ...) is composing, Enter accepts its suggestion.
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
      e.preventDefault()
      void send(input)
    }
  }

  /** Keeps the open chat in the Chats list and gives the next one a new id. */
  function archiveCurrent() {
    setPastChats((past) => archiveChat(past, { id: chatId, messages, entries }))
    setChatId(newChatId())
  }

  /** A new chat starts clean everywhere: the conversation and the panel that explains it. */
  function newChat() {
    archiveCurrent()
    setMessages([])
    setEntries([])
    setSelectedId(null)
    setPanelView('answer')
    setInput('')
    inputRef.current?.focus()
  }

  /** Swaps a previous chat in; the open chat goes to the top of the list. */
  function openPast(id: string) {
    const chat = pastChats.find((c) => c.id === id)
    if (!chat || pending) return
    setPastChats((past) => archiveChat(past, { id: chatId, messages, entries }).filter((c) => c.id !== id))
    setChatId(chat.id)
    setMessages(chat.messages)
    setEntries(chat.entries)
    setSelectedId(null)
    setPanelView('answer')
    setInput('')
  }

  /** Opens the panel card for one answer (from the chip under it). */
  function inspect(id: number) {
    setSelectedId(id)
    setPanelView('answer')
    if (isDesktop()) setShowInspector(true)
    else setSheetOpen(true)
  }

  // Answer number in this chat, matching the "#n" on its panel card.
  const numberOf = new Map(entries.map((e, i) => [e.id, entries.length - i]))

  const sidebar: ChatSidebarProps = {
    current: messages.length > 0 ? chatTitle(messages) : null,
    chats: pastChats,
    pending,
    canStartNew: !pending && (messages.length > 0 || entries.length > 0),
    theme,
    onNew: () => {
      newChat()
      setDrawerOpen(false)
    },
    onOpen: (id) => {
      openPast(id)
      setDrawerOpen(false)
    },
    onDelete: (id) => setPastChats((past) => past.filter((c) => c.id !== id)),
    onClear: () => setPastChats([]),
    onToggleTheme: toggle,
  }

  function toggleInspector() {
    if (isDesktop()) setShowInspector((v) => !v)
    else setSheetOpen(true)
  }

  return (
    <div className="bg-app flex h-full flex-col">
      <header className="sticky top-0 z-20 border-b border-zinc-200/70 bg-white/75 backdrop-blur-xl dark:border-zinc-800/80 dark:bg-zinc-950/75">
        <div className="mx-auto flex max-w-[100rem] items-center justify-between gap-3 px-4 py-3">
          <div className="flex min-w-0 items-center gap-3">
            <HeaderButton onClick={() => setDrawerOpen(true)} label="Open chats" title="Chats" className="xl:hidden">
              <Menu className="size-4" aria-hidden />
            </HeaderButton>
            <PaySetuMark />
            <div className="min-w-0">
              <p className="flex items-center gap-2 font-semibold leading-tight tracking-tight">
                PaySetu Support
                <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-50 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:bg-emerald-500/10 dark:text-emerald-300">
                  <span className="relative flex size-1.5">
                    <span className="absolute inline-flex size-full animate-ping-slow rounded-full bg-emerald-500" aria-hidden />
                    <span className="relative inline-flex size-1.5 rounded-full bg-emerald-500" aria-hidden />
                  </span>
                  Online
                </span>
              </p>
              <p className="truncate text-xs text-zinc-500 dark:text-zinc-400">Fictional payments app · example Prahari integration</p>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-1.5">
            <button
              type="button"
              onClick={toggleInspector}
              aria-pressed={showInspector}
              aria-label="What Prahari did"
              title="See how Prahari handled each message"
              className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-lg bg-gradient-to-b from-guard-500 to-guard-600 px-3 text-sm font-medium text-white shadow-sm shadow-guard-700/30 ring-1 ring-inset ring-white/15 transition-all hover:shadow-md hover:shadow-guard-600/30 hover:brightness-110 active:scale-[0.97]"
            >
              <span className="hidden lg:inline-flex">
                {showInspector ? <PanelRightClose className="size-4" aria-hidden /> : <PanelRightOpen className="size-4" aria-hidden />}
              </span>
              <span className="lg:hidden">{showInspector ? <EyeOff className="size-4" aria-hidden /> : <Eye className="size-4" aria-hidden />}</span>
              <span className="hidden sm:inline">{showInspector ? 'Hide' : 'Show'} what Prahari did</span>
              <span className="sm:hidden">Prahari</span>
            </button>
          </div>
        </div>
      </header>

      <main
        className={cn(
          'mx-auto grid min-h-0 w-full max-w-[100rem] flex-1 gap-4 p-3 sm:p-4',
          showInspector ? 'lg:grid-cols-[1fr_27rem] xl:grid-cols-[16rem_1fr_27rem]' : 'xl:grid-cols-[16rem_1fr]',
        )}
      >
        <ChatSidebar {...sidebar} className="hidden xl:flex" />
        <section
          aria-label="Chat with PaySetu support"
          className="relative flex min-h-0 flex-col overflow-hidden rounded-2xl border border-zinc-200/80 bg-white/90 shadow-soft backdrop-blur dark:border-zinc-800 dark:bg-zinc-900/60 dark:shadow-none"
        >
          <div ref={listRef} className="flex-1 space-y-5 overflow-y-auto px-4 pb-6 pt-5 sm:px-6" aria-live="polite">
            {messages.length === 0 && <Welcome panelOpen={showInspector} onPick={(t) => void send(t, true)} />}
            {messages.map((m) => (
              <Message
                key={m.id}
                message={m}
                showMeta={showInspector}
                number={numberOf.get(m.id) ?? 0}
                selected={m.id === selectedId}
                onInspect={() => inspect(m.id)}
              />
            ))}
            {pending && <Typing />}
          </div>

          {messages.length > 0 && (
            <div
              className="flex items-center gap-2 overflow-x-auto px-4 pb-2 pt-1 [mask-image:linear-gradient(to_right,black_calc(100%-2.5rem),transparent)] sm:px-6"
              role="group" aria-label="Demo questions, each opens a new chat">
              <span className="shrink-0 text-[11px] font-medium text-zinc-400" title="Prahari caches whole conversations, so a demo question is asked in a new chat to match earlier answers.">
                Try in a new chat:
              </span>
              {SUGGESTIONS.map((s) => {
                const Icon = KIND_STYLE[s.kind].icon
                return (
                  <button
                    key={s.label}
                    type="button"
                    disabled={pending}
                    onClick={() => void send(s.text, true)}
                    title={s.hint}
                    className="inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-full border border-zinc-200 bg-white px-3 py-1.5 text-xs font-medium text-zinc-600 transition-all hover:-translate-y-px hover:border-brand-300 hover:text-brand-700 hover:shadow-sm active:translate-y-0 disabled:cursor-not-allowed disabled:opacity-50 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300 dark:hover:border-brand-500/60 dark:hover:text-brand-300"
                  >
                    <Icon className="size-3.5" aria-hidden />
                    {s.label}
                  </button>
                )
              })}
            </div>
          )}

          <form onSubmit={onSubmit} className="px-3 pb-3 sm:px-4 sm:pb-4">
            <div className="flex items-end gap-2 rounded-2xl border border-zinc-200 bg-white p-1.5 pl-4 shadow-composer transition-[border-color,box-shadow] focus-within:border-brand-400 focus-within:ring-4 focus-within:ring-brand-500/15 dark:border-zinc-700 dark:bg-zinc-950 dark:focus-within:border-brand-500">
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
                className="max-h-40 min-h-9 flex-1 resize-none bg-transparent py-2 text-sm leading-relaxed outline-none placeholder:text-zinc-400"
              />
              <button
                type="submit"
                disabled={pending || !input.trim()}
                aria-label="Send"
                title="Send (Enter)"
                className="grid size-9 shrink-0 cursor-pointer place-items-center rounded-xl bg-gradient-to-b from-brand-500 to-brand-600 text-white shadow-sm shadow-brand-700/30 transition-all hover:shadow-md hover:shadow-brand-600/30 hover:brightness-110 active:scale-90 disabled:cursor-not-allowed disabled:from-zinc-300 disabled:to-zinc-300 disabled:shadow-none dark:disabled:from-zinc-700 dark:disabled:to-zinc-700"
              >
                <ArrowUp className="size-4" strokeWidth={2.5} aria-hidden />
              </button>
            </div>
            <p className="mt-1.5 hidden px-2 text-[11px] text-zinc-400 sm:block">
              <kbd className="font-sans font-medium text-zinc-500">Enter</kbd> to send ·{' '}
              <kbd className="font-sans font-medium text-zinc-500">Shift + Enter</kbd> for a new line · Use made-up details only
            </p>
          </form>
        </section>

        {showInspector && <Inspector entries={entries} selectedId={selectedId} view={panelView} onView={setPanelView} onSelect={setSelectedId} className="hidden lg:flex" />}
      </main>

      {/* Below xl: the menu button opens the chats as a drawer from the left. */}
      {drawerOpen && (
        <div className="fixed inset-0 z-40 xl:hidden" role="dialog" aria-modal="true" aria-label="Chats">
          <button type="button" aria-label="Close chats" tabIndex={-1} className="absolute inset-0 animate-[fade-up_0.2s_ease-out_both] bg-zinc-950/40 backdrop-blur-sm" onClick={() => setDrawerOpen(false)} />
          <div className="absolute inset-y-0 left-0 flex w-[min(18rem,85vw)] animate-[drawer-in_0.3s_var(--ease-out-expo)_both] p-2">
            <ChatSidebar {...sidebar} onClose={() => setDrawerOpen(false)} className="w-full" />
          </div>
        </div>
      )}

      {/* Mobile: the header button opens the panel as a slide-up sheet. */}
      {sheetOpen && (
        <div className="fixed inset-0 z-40 lg:hidden" role="dialog" aria-modal="true" aria-label="What Prahari did">
          <button type="button" aria-label="Close panel" className="absolute inset-0 animate-[fade-up_0.2s_ease-out_both] bg-zinc-950/40 backdrop-blur-sm" onClick={() => setSheetOpen(false)} />
          <div className="absolute inset-x-0 bottom-0 flex max-h-[85vh] animate-sheet-up flex-col">
            <div className="mx-auto mb-2 h-1 w-10 rounded-full bg-white/70" aria-hidden />
            <Inspector entries={entries} selectedId={selectedId} view={panelView} onView={setPanelView} onSelect={setSelectedId} onClose={() => setSheetOpen(false)} className="rounded-b-none" />
          </div>
        </div>
      )}

      <footer className="pb-3 text-center text-[11px] text-zinc-500 dark:text-zinc-500">
        PaySetu is a fictional company. Every AI call goes through{' '}
        <a className="font-medium text-guard-600 underline-offset-2 hover:underline dark:text-guard-400" href="https://github.com/dev-jeeva1225/prahari-ai" target="_blank" rel="noreferrer">
          Prahari AI
        </a>
        .
      </footer>
    </div>
  )
}

function HeaderButton({
  onClick,
  label,
  title,
  disabled,
  className,
  children,
}: {
  onClick: () => void
  label: string
  title: string
  disabled?: boolean
  className?: string
  children: React.ReactNode
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled}
      aria-label={label}
      title={title}
      className={cn(className, "inline-flex h-9 min-w-9 cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-2.5 text-sm font-medium text-zinc-700 shadow-sm transition-all hover:border-zinc-300 hover:bg-zinc-50 active:scale-[0.97] disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:bg-white dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:border-zinc-700 dark:hover:bg-zinc-800")}
    >
      {children}
    </button>
  )
}

function Message({
  message: m,
  showMeta,
  number,
  selected,
  onInspect,
}: {
  message: UiMessage
  showMeta: boolean
  number: number
  selected: boolean
  onInspect: () => void
}) {
  const mine = m.role === 'user'
  return (
    <div className={cn('flex animate-[fade-up_0.35s_var(--ease-out-expo)_both] items-end gap-2.5', mine ? 'justify-end' : 'justify-start')}>
      {!mine && <PaySetuMark className="mt-1 size-7 self-start rounded-lg" />}
      <div className={cn('flex max-w-[85%] flex-col sm:max-w-[75%]', mine ? 'items-end' : 'items-start')}>
        <div
          className={cn(
            'px-4 py-2.5 text-sm leading-relaxed shadow-sm',
            mine && 'rounded-2xl rounded-br-md bg-gradient-to-br from-brand-500 to-brand-600 text-white shadow-brand-700/20',
            !mine && !m.error && 'rounded-2xl rounded-bl-md border border-zinc-200/80 bg-white text-zinc-800 dark:border-zinc-700/60 dark:bg-zinc-800/80 dark:text-zinc-100',
            !mine && m.error && 'rounded-2xl rounded-bl-md border border-amber-200 bg-amber-50 text-amber-900 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-200',
          )}
        >
          {mine || m.error ? <p className="whitespace-pre-wrap break-words">{m.content}</p> : <ReplyText text={m.content} />}
        </div>
        <span className="mt-1 px-1 text-[11px] text-zinc-400">
          {mine ? 'You' : 'PaySetu assistant'} · {timeFormat.format(m.at)}
        </span>
        {showMeta && m.meta && !m.error && <MetaStrip meta={m.meta} number={number} selected={selected} onInspect={onInspect} />}
      </div>
    </div>
  )
}

function Typing() {
  return (
    <div className="flex animate-[fade-up_0.3s_var(--ease-out-expo)_both] items-end gap-2.5" role="status" aria-label="PaySetu assistant is typing">
      <PaySetuMark className="size-7 rounded-lg" />
      <div className="flex items-center gap-1 rounded-2xl rounded-bl-md border border-zinc-200/80 bg-white px-4 py-3.5 shadow-sm dark:border-zinc-700/60 dark:bg-zinc-800/80">
        {[0, 1, 2].map((i) => (
          <span key={i} className="typing-dot size-1.5 rounded-full bg-zinc-400" style={{ animationDelay: `${i * 0.15}s` }} />
        ))}
      </div>
    </div>
  )
}

function Welcome({ panelOpen, onPick }: { panelOpen: boolean; onPick: (text: string) => void }) {
  return (
    <div className="mx-auto max-w-2xl pb-6 pt-8 text-center sm:pb-10 sm:pt-14">
      <div className="mx-auto mb-5 w-fit animate-[scale-in_0.4s_var(--ease-out-expo)_both]">
        <PaySetuMark className="size-14 rounded-2xl" />
      </div>
      <h1 className="animate-in text-2xl font-semibold tracking-tight text-balance sm:text-3xl" style={{ '--i': 1 } as React.CSSProperties}>
        Hi! How can we help with your payments today?
      </h1>
      <p className="mx-auto mt-2 max-w-md animate-in text-sm text-zinc-600 dark:text-zinc-400" style={{ '--i': 2 } as React.CSSProperties}>
        {panelOpen ? (
          <>
            This is what a customer sees. The <strong className="font-semibold text-guard-600 dark:text-guard-400">Prahari panel</strong> shows the gateway's
            work behind each answer.
          </>
        ) : (
          <>
            This is what a customer sees. Open <strong className="font-semibold text-guard-600 dark:text-guard-400">“what Prahari did”</strong> to see the
            gateway's work behind each answer.
          </>
        )}
      </p>
      <ul className="mt-8 grid gap-3 text-left sm:grid-cols-2">
        {SUGGESTIONS.map((s, i) => {
          const k = KIND_STYLE[s.kind]
          const Icon = k.icon
          return (
            <li key={s.label} className={cn('animate-in', i === SUGGESTIONS.length - 1 && 'sm:col-span-2')} style={{ '--i': i + 3 } as React.CSSProperties}>
              <button
                type="button"
                onClick={() => onPick(s.text)}
                className="card-hover group flex h-full w-full cursor-pointer gap-3 rounded-xl border border-zinc-200/80 bg-white p-3.5 text-left shadow-soft dark:border-zinc-800 dark:bg-zinc-900 dark:shadow-none"
              >
                <span className={cn('grid size-9 shrink-0 place-items-center rounded-lg transition-transform group-hover:scale-110', k.tile)}>
                  <Icon className="size-4" aria-hidden />
                </span>
                <span className="min-w-0">
                  <span className="flex items-center gap-2">
                    <span className="text-sm font-semibold">{s.label}</span>
                    <span className="rounded-full bg-zinc-100 px-1.5 py-px text-[10px] font-medium uppercase tracking-wider text-zinc-500 dark:bg-zinc-800 dark:text-zinc-400">
                      {k.tag}
                    </span>
                  </span>
                  <span className="mt-1 block text-sm text-zinc-700 dark:text-zinc-300">{s.text}</span>
                  <span className="mt-1.5 flex items-start gap-1 text-xs text-zinc-500 dark:text-zinc-400">
                    <Sparkles className="mt-0.5 size-3 shrink-0 text-brand-400" aria-hidden />
                    {s.hint}
                  </span>
                </span>
              </button>
            </li>
          )
        })}
      </ul>
    </div>
  )
}
