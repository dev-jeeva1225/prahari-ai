import { useQuery } from '@tanstack/react-query'
import {
  ArrowUp,
  ArrowUpRight,
  Check,
  ChevronDown,
  Copy,
  Info,
  KeyRound,
  Loader2,
  Quote,
  RotateCcw,
  ShieldCheck,
  Sparkles,
  Zap,
  Database,
  type LucideIcon,
} from 'lucide-react'
import { useEffect, useId, useRef, useState, type FormEvent, type KeyboardEvent, type ReactNode } from 'react'
import { api, ApiError } from '@/lib/api'
import { cn } from '@/lib/cn'
import { repoDocUrl } from '@/lib/links'
import { AskAnswerSchema, AskSearchSchema, AskStatusSchema, type AskReason, type AskSource } from '@/lib/schemas'
import { PanelHeader } from './PanelHeader'

const MAX_LENGTH = 300

const suggestions: { icon: LucideIcon; text: string }[] = [
  { icon: Database, text: 'How does the semantic cache avoid wrong answers?' },
  { icon: ShieldCheck, text: 'Which personal data is masked?' },
  { icon: Zap, text: 'What happens when a provider is down?' },
  { icon: KeyRound, text: 'How do I rotate an API key?' },
]

const reasonText: Record<AskReason, string> = {
  NOT_IN_DOCS: "The docs don't cover this. These sections came closest.",
  OFF_TOPIC: 'I only answer questions about Prahari. These sections came closest.',
  ANSWERS_OFF: 'No AI model is connected to this server, so here is the closest passage and the sections that match.',
  QUOTA: "Today's free written answers are used up, so here are the sections that match.",
  UNCITED: "I couldn't write an answer backed by the docs. These sections match your question.",
  UNAVAILABLE: 'The model is unavailable right now, so here are the sections that match.',
}

const cacheText: Record<string, string> = { exact: 'exact cache hit', semantic: 'semantic cache hit', miss: 'fresh answer' }

type Trace = { requestId: string; cache: string | null; provider: string | null; latencyMs: number }
type Reply = { answer: string | null; cited: number[]; reason: AskReason | null; sources: AskSource[]; trace: Trace | null }
type Turn = { id: number; question: string } & (
  | { status: 'pending' }
  | { status: 'done'; reply: Reply }
  | { status: 'error'; error: string }
)

/**
 * The conversation with Juno. Each question is answered on its own from the docs: by a written answer
 * with numbered citations when a model is configured, or by the matching sections when it is not.
 * State lives only while the panel is open.
 */
export function AskChat({ onClose }: { onClose: () => void }) {
  const [turns, setTurns] = useState<Turn[]>([])
  const nextId = useRef(1)
  const scrollRef = useRef<HTMLDivElement>(null)
  const status = useQuery({
    queryKey: ['ask-status'],
    queryFn: () => api.get('/api/v1/ask/status', AskStatusSchema),
    staleTime: 60_000,
  })
  const answersOn = status.data?.answers ?? true
  const busy = turns.some((t) => t.status === 'pending')

  // Keep the newest question in view as it is asked and answered.
  const last = turns.at(-1)
  useEffect(() => {
    if (!last) return
    const el = scrollRef.current?.querySelector<HTMLElement>(`[data-turn="${last.id}"]`)
    el?.scrollIntoView?.({ block: 'start', behavior: 'smooth' })
  }, [last?.id, last?.status, last])

  async function ask(question: string) {
    const q = question.trim()
    if (!q || busy) return
    const id = nextId.current++
    setTurns((ts) => [...ts, { id, question: q, status: 'pending' }])
    try {
      const reply = await fetchReply(q, answersOn)
      setTurns((ts) => ts.map((t) => (t.id === id ? { id, question: q, status: 'done', reply } : t)))
    } catch (error) {
      setTurns((ts) => ts.map((t) => (t.id === id ? { id, question: q, status: 'error', error: errorText(error) } : t)))
    }
  }

  function retry(turn: Turn) {
    if (busy) return // ask() would refuse, and the question would be gone
    setTurns((ts) => ts.filter((t) => t.id !== turn.id))
    void ask(turn.question)
  }

  const newChat =
    turns.length > 0 ? (
      <button
        type="button"
        onClick={() => setTurns([])}
        disabled={busy}
        title="New chat"
        aria-label="New chat"
        className="grid size-8 cursor-pointer place-items-center rounded-lg text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-zinc-800 dark:hover:text-white"
      >
        <RotateCcw className="size-4" aria-hidden />
      </button>
    ) : null

  return (
    <>
      <PanelHeader onClose={onClose} actions={newChat} />
      <div ref={scrollRef} className="min-h-0 flex-1 overflow-y-auto overscroll-contain">
        {turns.length === 0 ? (
          <Welcome chunks={status.data?.chunks} onPick={(q) => void ask(q)} />
        ) : (
          <div aria-live="polite" className="space-y-6 px-4 py-5">
            {turns.map((t) => (
              <TurnView key={t.id} turn={t} answersOn={answersOn} chunks={status.data?.chunks} retryDisabled={busy} onRetry={() => retry(t)} />
            ))}
          </div>
        )}
      </div>
      <Composer busy={busy} onSend={(q) => void ask(q)} />
    </>
  )
}

async function fetchReply(question: string, answersOn: boolean): Promise<Reply> {
  if (answersOn) return api.post('/api/v1/ask', AskAnswerSchema, { question })
  const r = await api.post('/api/v1/ask/search', AskSearchSchema, { question })
  return { answer: null, cited: [], reason: r.onTopic ? 'ANSWERS_OFF' : 'OFF_TOPIC', sources: r.sources, trace: null }
}

function errorText(error: unknown): string {
  if (error instanceof ApiError) return error.message
  return 'Could not reach the server. It may be waking up; try again in a minute.'
}

function Welcome({ chunks, onPick }: { chunks: number | undefined; onPick: (q: string) => void }) {
  return (
    <div className="flex min-h-full flex-col justify-center px-4 py-8">
      <span className="grid size-11 place-items-center rounded-2xl bg-linear-to-br from-brand-500 to-accent-500 text-white shadow-glow">
        <Sparkles className="size-5" aria-hidden />
      </span>
      <h3 className="mt-4 text-lg font-semibold">Hey, I&apos;m Juno. Ask me anything about Prahari.</h3>
      <p className="mt-1 text-sm leading-relaxed text-zinc-500">
        I answer from the project&apos;s docs and design notes{chunks ? ` (${chunks} sections)` : ''} and link every source. Answers run
        through Prahari&apos;s own gateway, so they are masked, cached and logged like any app&apos;s.
      </p>
      <p className="mt-5 mb-2 text-xs font-medium text-zinc-500">Try one of these</p>
      <div className="grid gap-2">
        {suggestions.map(({ icon: Icon, text }) => (
          <button
            key={text}
            type="button"
            onClick={() => onPick(text)}
            className="group flex cursor-pointer items-center gap-3 rounded-xl border border-zinc-200 bg-white px-3 py-2.5 text-left text-sm text-zinc-700 transition-colors hover:border-brand-400 hover:bg-brand-50/40 dark:border-zinc-800 dark:bg-zinc-900/60 dark:text-zinc-300 dark:hover:bg-brand-500/5"
          >
            <Icon className="size-4 shrink-0 text-brand-500" aria-hidden />
            <span className="flex-1">{text}</span>
            <ArrowUpRight className="size-3.5 text-zinc-300 transition-colors group-hover:text-brand-500 dark:text-zinc-600" aria-hidden />
          </button>
        ))}
      </div>
    </div>
  )
}

function TurnView({ turn, answersOn, chunks, retryDisabled, onRetry }: {
  turn: Turn
  answersOn: boolean
  chunks: number | undefined
  retryDisabled: boolean
  onRetry: () => void
}) {
  return (
    <div data-turn={turn.id} className="scroll-mt-4 space-y-3">
      <div className="flex justify-end">
        <p className="max-w-[85%] rounded-2xl rounded-br-md bg-brand-600 px-3.5 py-2 text-sm text-white dark:bg-brand-500 dark:text-zinc-950">
          {turn.question}
        </p>
      </div>
      <div className="flex gap-2.5">
        <span className="mt-0.5 grid size-6 shrink-0 place-items-center rounded-md bg-linear-to-br from-brand-500 to-accent-500 text-white">
          <Sparkles className="size-3.5" aria-hidden />
        </span>
        <div className="min-w-0 flex-1">
          {turn.status === 'pending' && <Thinking answersOn={answersOn} chunks={chunks} />}
          {turn.status === 'error' && (
            <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2.5 text-sm text-rose-800 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-200">
              {turn.error}{' '}
              <button type="button" onClick={onRetry} disabled={retryDisabled} className="cursor-pointer font-medium underline underline-offset-2 disabled:cursor-default disabled:opacity-50">
                Try again
              </button>
            </div>
          )}
          {turn.status === 'done' && <ReplyView turnId={turn.id} reply={turn.reply} />}
        </div>
      </div>
    </div>
  )
}

/** What the server is doing: search first, then the model writes. Timed on the client. */
function Thinking({ answersOn, chunks }: { answersOn: boolean; chunks: number | undefined }) {
  const [writing, setWriting] = useState(false)
  useEffect(() => {
    if (!answersOn) return
    const t = setTimeout(() => setWriting(true), 900)
    return () => clearTimeout(t)
  }, [answersOn])
  const steps = [
    { label: `Searching ${chunks ? `${chunks} doc sections` : 'the docs'}`, done: writing },
    ...(answersOn ? [{ label: 'Writing an answer with citations', done: false, active: writing }] : []),
  ]
  return (
    <div className="space-y-3">
      <ul className="space-y-1.5 text-sm">
        {steps.map((s, i) => (
          <li key={s.label} className={cn('flex items-center gap-2', i > 0 && !('active' in s && s.active) ? 'text-zinc-400' : 'text-zinc-600 dark:text-zinc-300')}>
            {s.done ? (
              <Check className="size-3.5 text-brand-500" aria-hidden />
            ) : i === 0 || ('active' in s && s.active) ? (
              <Loader2 className="size-3.5 animate-spin text-brand-500" aria-hidden />
            ) : (
              <span className="size-3.5 rounded-full border border-zinc-300 dark:border-zinc-700" aria-hidden />
            )}
            {s.label}
          </li>
        ))}
      </ul>
      <div className="space-y-2" aria-hidden>
        {['w-full', 'w-11/12', 'w-2/3'].map((w) => (
          <div key={w} className={cn('h-3 animate-pulse rounded-full bg-zinc-200/80 dark:bg-zinc-800', w)} />
        ))}
      </div>
    </div>
  )
}

function ReplyView({ turnId, reply }: { turnId: number; reply: Reply }) {
  const cited = new Set(reply.cited)
  const primary = reply.answer ? reply.sources.filter((s) => cited.has(s.number)) : reply.sources
  const more = reply.answer ? reply.sources.filter((s) => !cited.has(s.number)) : []
  const [showMore, setShowMore] = useState(false)
  const sourceId = (n: number) => `ask-${turnId}-source-${n}`

  function jumpTo(n: number) {
    if (!cited.has(n)) setShowMore(true)
    requestAnimationFrame(() => {
      const el = document.getElementById(sourceId(n))
      el?.scrollIntoView?.({ block: 'nearest', behavior: 'smooth' })
      el?.classList.add('ring-2', 'ring-brand-400')
      setTimeout(() => el?.classList.remove('ring-2', 'ring-brand-400'), 1200)
    })
  }

  // Without a written answer, the best-matching passage still answers many questions. Not shown when
  // the docs do not cover the question or it is off topic: the closest passage would mislead.
  const best = !reply.answer && reply.reason && relevantReasons.has(reply.reason) ? reply.sources[0] : undefined

  return (
    <div className="space-y-3">
      {reply.answer && <AnswerText text={reply.answer} onCite={jumpTo} />}
      {best && <BestMatch source={best} />}
      {reply.reason && (
        <p className="flex gap-2 rounded-xl bg-zinc-100 px-3 py-2.5 text-sm text-zinc-700 dark:bg-zinc-900 dark:text-zinc-300">
          <Info className="mt-0.5 size-4 shrink-0 text-zinc-400" aria-hidden />
          {reasonText[reply.reason]}
        </p>
      )}
      {reply.sources.length === 0 ? (
        <p className="text-sm text-zinc-500">Nothing in the docs matches. Try other words.</p>
      ) : (
        <div>
          <p className="mb-1.5 text-xs font-medium text-zinc-500">{reply.answer ? 'Sources' : 'Closest sections'}</p>
          <ol className="space-y-1.5">
            {primary.map((s) => (
              <SourceCard key={s.number} id={sourceId(s.number)} source={s} />
            ))}
            {showMore && more.map((s) => <SourceCard key={s.number} id={sourceId(s.number)} source={s} />)}
          </ol>
          {more.length > 0 && !showMore && (
            <button
              type="button"
              onClick={() => setShowMore(true)}
              className="mt-1.5 inline-flex cursor-pointer items-center gap-1 text-xs text-zinc-500 hover:text-zinc-900 dark:hover:text-white"
            >
              <ChevronDown className="size-3.5" aria-hidden />
              {more.length} more related {more.length === 1 ? 'section' : 'sections'}
            </button>
          )}
        </div>
      )}
      {reply.answer && <ReplyFooter answer={reply.answer} trace={reply.trace} />}
    </div>
  )
}

const relevantReasons = new Set<AskReason>(['ANSWERS_OFF', 'QUOTA', 'UNAVAILABLE', 'UNCITED'])

/** The top section's passage, quoted, for when no written answer is available. */
function BestMatch({ source }: { source: AskSource }) {
  const heading = source.headings.at(-1) ?? source.title
  return (
    <figure className="rounded-xl border border-zinc-200 bg-white p-3 dark:border-zinc-800 dark:bg-zinc-900/60">
      <figcaption className="mb-1.5 flex items-center gap-1.5 text-xs font-medium text-zinc-500">
        <Quote className="size-3.5 text-brand-500" aria-hidden />
        Best match: {heading}
      </figcaption>
      <blockquote className="border-l-2 border-brand-400 pl-3 text-sm leading-relaxed text-zinc-700 dark:text-zinc-300">{source.excerpt}</blockquote>
    </figure>
  )
}

function SourceCard({ id, source }: { id: string; source: AskSource }) {
  const heading = source.headings.at(-1) ?? source.title
  const parent = source.headings.length > 1 ? `${source.title} › ${source.headings.slice(0, -1).join(' › ')}` : source.title
  return (
    <li id={id} className="rounded-lg transition-shadow">
      <a
        href={repoDocUrl(source.path, source.anchor)}
        target="_blank"
        rel="noreferrer"
        title={source.excerpt}
        className="group flex items-start gap-2.5 rounded-lg border border-zinc-200 bg-white px-3 py-2 transition-colors hover:border-brand-400 dark:border-zinc-800 dark:bg-zinc-900/60"
      >
        <span className="mt-0.5 grid size-5 shrink-0 place-items-center rounded-md bg-brand-50 font-mono text-[11px] font-semibold text-brand-700 dark:bg-brand-500/10 dark:text-brand-300">
          {source.number}
        </span>
        <span className="min-w-0 flex-1">
          <span className="block truncate text-sm font-medium text-zinc-800 dark:text-zinc-200">{heading}</span>
          <span className="block truncate text-xs text-zinc-500">{parent}</span>
        </span>
        <ArrowUpRight className="mt-0.5 size-3.5 shrink-0 text-zinc-300 group-hover:text-brand-500 dark:text-zinc-600" aria-hidden />
      </a>
    </li>
  )
}

function ReplyFooter({ answer, trace }: { answer: string; trace: Trace | null }) {
  const [copied, setCopied] = useState(false)
  async function copy() {
    try {
      await navigator.clipboard.writeText(answer)
      setCopied(true)
      setTimeout(() => setCopied(false), 1500)
    } catch {
      // Clipboard blocked: nothing to do.
    }
  }
  const parts = trace ? [trace.provider, trace.cache ? (cacheText[trace.cache] ?? trace.cache) : null, `${(trace.latencyMs / 1000).toFixed(1)} s`].filter(Boolean) : []
  return (
    <div className="flex flex-wrap items-center gap-2 pt-1">
      <button
        type="button"
        onClick={() => void copy()}
        className="inline-flex cursor-pointer items-center gap-1 rounded-md px-1.5 py-1 text-xs text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
      >
        {copied ? <Check className="size-3.5" aria-hidden /> : <Copy className="size-3.5" aria-hidden />}
        {copied ? 'Copied' : 'Copy'}
      </button>
      {trace && (
        <span
          title={`Gateway request ${trace.requestId}`}
          className="inline-flex items-center gap-1 rounded-full border border-zinc-200 px-2 py-0.5 text-[11px] text-zinc-500 dark:border-zinc-800"
        >
          <ShieldCheck className="size-3 text-brand-500" aria-hidden />
          via Prahari · {parts.join(' · ')}
        </span>
      )}
    </div>
  )
}

function Composer({ busy, onSend }: { busy: boolean; onSend: (q: string) => void }) {
  const inputId = useId()
  const [text, setText] = useState('')
  const ref = useRef<HTMLTextAreaElement>(null)

  // The panel opens on request, so the cursor starts in the question box.
  useEffect(() => ref.current?.focus(), [])

  // Grow with the text, up to about six lines.
  useEffect(() => {
    const el = ref.current
    if (!el) return
    el.style.height = 'auto'
    el.style.height = `${Math.min(el.scrollHeight, 144)}px`
  }, [text])

  function send(e?: FormEvent) {
    e?.preventDefault()
    if (!text.trim() || busy) return
    onSend(text)
    setText('')
  }

  function onKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) send(e)
  }

  return (
    <form onSubmit={send} className="border-t border-zinc-200 px-3 pt-3 pb-2 dark:border-zinc-800">
      <label htmlFor={inputId} className="sr-only">
        Ask a question about Prahari
      </label>
      <div className="flex items-end gap-2 rounded-2xl border border-zinc-200 bg-white p-1.5 pl-3 transition-colors focus-within:border-brand-400 focus-within:ring-2 focus-within:ring-brand-500/20 dark:border-zinc-800 dark:bg-zinc-900">
        <textarea
          id={inputId}
          ref={ref}
          rows={1}
          value={text}
          maxLength={MAX_LENGTH}
          onChange={(e) => setText(e.target.value)}
          onKeyDown={onKeyDown}
          placeholder="Ask anything about Prahari…"
          className="max-h-36 min-h-8 flex-1 resize-none bg-transparent py-1.5 text-sm outline-none placeholder:text-zinc-400 focus-visible:outline-none"
        />
        <button
          type="submit"
          disabled={!text.trim() || busy}
          aria-label="Send"
          className="grid size-8 shrink-0 cursor-pointer place-items-center rounded-xl bg-brand-600 text-white transition-colors hover:bg-brand-700 disabled:cursor-not-allowed disabled:bg-zinc-200 disabled:text-zinc-400 dark:disabled:bg-zinc-800 dark:disabled:text-zinc-600"
        >
          {busy ? <Loader2 className="size-4 animate-spin" aria-hidden /> : <ArrowUp className="size-4" aria-hidden />}
        </button>
      </div>
      <p className="mt-1.5 flex justify-between gap-2 px-1 text-[11px] text-zinc-400">
        <span>AI can be wrong. Check the sources. Each question is answered on its own.</span>
        {text.length > MAX_LENGTH - 60 && (
          <span className="shrink-0 tabular-nums">
            {text.length}/{MAX_LENGTH}
          </span>
        )}
      </p>
    </form>
  )
}

type ListBlock = { kind: 'list'; ordered: boolean; items: string[]; start: number }
type Block = { kind: 'code'; text: string } | { kind: 'text'; text: string } | ListBlock

/** Splits the model's short Markdown into fenced code, lists and paragraphs. */
function parseAnswer(text: string): Block[] {
  const blocks: Block[] = []
  text.split(/(```[^\n]*\n[\s\S]*?(?:```|$))/).forEach((chunk, i) => {
    if (i % 2 === 1) {
      blocks.push({ kind: 'code', text: chunk.replace(/^```[^\n]*\n/, '').replace(/\s*```$/, '') })
      return
    }
    let open = false // whether the next plain line continues the current paragraph
    let list = null as ListBlock | null
    for (const line of chunk.split('\n')) {
      const item = /^(\s*)(?:[-*]|(\d{1,3})[.)])\s+(.*)$/.exec(line)
      const indented = /^\s{2,}\S/.test(line)
      if (!line.trim()) {
        open = false
      } else if (list && indented && (!item || list.ordered)) {
        // A wrapped line, or a detail below a numbered step, stays with that step.
        list.items[list.items.length - 1] += ` ${item ? item[3] : line.trim()}`
      } else if (item) {
        const ordered = item[2] !== undefined
        if (list?.ordered !== ordered) {
          list = { kind: 'list', ordered, items: [], start: Number(item[2] ?? 1) }
          blocks.push(list)
        }
        list.items.push(item[3] ?? '')
        open = false
      } else {
        const last = blocks[blocks.length - 1]
        if (open && last?.kind === 'text') last.text += ` ${line.trim()}`
        else blocks.push({ kind: 'text', text: line.trim() })
        open = true
        list = null
      }
    }
  })
  return blocks
}

/** Renders the model's short Markdown as text, never as HTML: paragraphs, lists, code, **bold** and [n] citations. */
function AnswerText({ text, onCite }: { text: string; onCite: (n: number) => void }) {
  return (
    <div className="space-y-2 text-sm leading-relaxed text-zinc-800 dark:text-zinc-200">
      {parseAnswer(text).map((b, i) => {
        if (b.kind === 'code') {
          return (
            <pre key={i} tabIndex={0} className="overflow-x-auto rounded-lg bg-zinc-100 p-3 font-mono text-[12px] leading-relaxed dark:bg-zinc-900">
              <code>{b.text}</code>
            </pre>
          )
        }
        if (b.kind === 'text') return <p key={i}>{inline(b.text, onCite)}</p>
        const items = b.items.map((item, j) => <li key={j}>{inline(item, onCite)}</li>)
        return b.ordered ? (
          <ol key={i} start={b.start} className="list-decimal space-y-1 pl-5 marker:text-zinc-400">
            {items}
          </ol>
        ) : (
          <ul key={i} className="list-disc space-y-1 pl-5 marker:text-zinc-400">
            {items}
          </ul>
        )
      })}
    </div>
  )
}

function inline(text: string, onCite: (n: number) => void): ReactNode[] {
  return text.split(/(\[\d+(?:,\s*\d+)*\]|`[^`]+`|\*\*[^*]+\*\*)/g).map((part, i) => {
    const citation = /^\[(\d+(?:,\s*\d+)*)\]$/.exec(part)
    if (citation) {
      return (
        <span key={i} className="mx-0.5 inline-flex gap-0.5 align-[1px]">
          {(citation[1] ?? '').split(/,\s*/).map((n) => (
            <button
              key={n}
              type="button"
              onClick={() => onCite(Number(n))}
              aria-label={`Source ${n}`}
              className="inline-grid h-4 min-w-4 cursor-pointer place-items-center rounded bg-brand-100 px-1 font-mono text-[10px] leading-none font-semibold text-brand-700 transition-colors hover:bg-brand-600 hover:text-white dark:bg-brand-500/15 dark:text-brand-300"
            >
              {n}
            </button>
          ))}
        </span>
      )
    }
    if (part.startsWith('`') && part.endsWith('`') && part.length > 1) {
      return (
        <code key={i} className="rounded bg-zinc-100 px-1 py-0.5 font-mono text-[12px] dark:bg-zinc-800">
          {part.slice(1, -1)}
        </code>
      )
    }
    if (part.startsWith('**') && part.endsWith('**') && part.length > 3) return <strong key={i}>{part.slice(2, -2)}</strong>
    return part
  })
}
