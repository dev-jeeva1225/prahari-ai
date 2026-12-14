import { useMutation, useQuery } from '@tanstack/react-query'
import { ArrowUpRight, BookOpen, Search, Sparkles } from 'lucide-react'
import { useId, useState, type FormEvent, type ReactNode } from 'react'
import { Button } from '@/components/ui/button'
import { Card, Input, Segmented } from '@/components/ui/primitives'
import { api, ApiError } from '@/lib/api'
import { cn } from '@/lib/cn'
import { repoDocUrl } from '@/lib/links'
import { AskAnswerSchema, AskSearchSchema, AskStatusSchema, type AskReason, type AskSource } from '@/lib/schemas'

type Mode = 'answer' | 'search'

const MAX_LENGTH = 300

const suggestions = [
  'How does the semantic cache avoid wrong answers?',
  'Which personal data is masked?',
  'What happens when a provider is down?',
  'How do I rotate an API key?',
]

const reasonText: Record<AskReason, string> = {
  NOT_IN_DOCS: 'The docs do not answer this. These sections came closest.',
  OFF_TOPIC: 'Ask Prahari only answers questions about Prahari. These sections came closest.',
  ANSWERS_OFF: 'Written answers are off on this server. These sections match your question.',
  QUOTA: "Today's free written answers are used up. These sections match your question.",
  UNCITED: 'The model answered without citing the docs, so the answer is not shown. These sections match your question.',
  UNAVAILABLE: 'The model is unavailable right now. These sections match your question.',
}

type Result =
  | { kind: 'answer'; answer: string | null; cited: number[]; reason: AskReason | null; sources: AskSource[]; trace: Trace | null }
  | { kind: 'search'; sources: AskSource[]; onTopic: boolean }

type Trace = { requestId: string; cache: string | null; provider: string | null; latencyMs: number }

/** Questions about Prahari, answered from its own docs: written answers with citations, or matching sections. */
export function AskPrahari() {
  const inputId = useId()
  const [question, setQuestion] = useState('')
  const [chosenMode, setMode] = useState<Mode | null>(null)
  const status = useQuery({
    queryKey: ['ask-status'],
    queryFn: () => api.get('/api/v1/ask/status', AskStatusSchema),
    staleTime: 60_000,
  })
  const answersOn = status.data?.answers ?? true
  const mode: Mode = chosenMode ?? (answersOn ? 'answer' : 'search')

  const ask = useMutation({
    mutationFn: async ({ q, m }: { q: string; m: Mode }): Promise<Result> => {
      if (m === 'search') {
        const r = await api.get(`/api/v1/ask/search?q=${encodeURIComponent(q)}`, AskSearchSchema)
        return { kind: 'search', sources: r.sources, onTopic: r.onTopic }
      }
      const r = await api.post('/api/v1/ask', AskAnswerSchema, { question: q })
      return { kind: 'answer', ...r }
    },
  })

  function submit(q: string) {
    const trimmed = q.trim()
    if (!trimmed || ask.isPending) return
    setQuestion(trimmed)
    ask.mutate({ q: trimmed, m: mode })
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault()
    submit(question)
  }

  return (
    <Card className="p-5 sm:p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="flex items-center gap-2 text-lg font-semibold tracking-tight">
          <Sparkles className="size-4 text-brand-500" aria-hidden />
          Ask Prahari
        </h2>
        <Segmented<Mode>
          label="Answer style"
          value={mode}
          onChange={setMode}
          options={[
            { value: 'answer', label: 'Written answer' },
            { value: 'search', label: 'Sections only' },
          ]}
        />
      </div>
      <p className="mt-1 text-sm text-zinc-500">
        Answers come only from Prahari&apos;s docs and cite them. Written answers run through Prahari itself, with the{' '}
        <code className="font-mono text-xs">docs-bot</code> key.
      </p>

      <form onSubmit={onSubmit} className="mt-4 flex flex-col gap-2 sm:flex-row">
        <label htmlFor={inputId} className="sr-only">
          Ask a question about Prahari
        </label>
        <Input
          id={inputId}
          value={question}
          maxLength={MAX_LENGTH}
          onChange={(e) => setQuestion(e.target.value)}
          placeholder="How does the cache tell ₹500 from ₹5000?"
          className="h-10 flex-1 px-3"
        />
        <Button type="submit" loading={ask.isPending} disabled={!question.trim()}>
          {mode === 'answer' ? <BookOpen className="size-4" aria-hidden /> : <Search className="size-4" aria-hidden />}
          {mode === 'answer' ? 'Ask' : 'Search'}
        </Button>
      </form>

      {!ask.data && !ask.isPending && !ask.isError && (
        <div className="mt-3 flex flex-wrap gap-2">
          {suggestions.map((s) => (
            <button
              key={s}
              type="button"
              onClick={() => submit(s)}
              className="cursor-pointer rounded-full border border-zinc-200 px-3 py-1 text-xs text-zinc-600 transition-colors hover:border-brand-400 hover:text-brand-700 dark:border-zinc-800 dark:text-zinc-400 dark:hover:text-brand-300"
            >
              {s}
            </button>
          ))}
        </div>
      )}

      <div aria-live="polite" className="mt-5 empty:hidden">
        {ask.isPending && <p className="text-sm text-zinc-500">{mode === 'answer' ? 'Reading the docs and writing an answer…' : 'Searching the docs…'}</p>}
        {ask.isError && <p className="text-sm text-rose-600 dark:text-rose-400">{errorText(ask.error)}</p>}
        {ask.data && !ask.isPending && <ResultView result={ask.data} />}
      </div>
    </Card>
  )
}

function errorText(error: unknown): string {
  if (error instanceof ApiError) return error.message
  return 'Could not reach the server. It may be waking up; try again in a minute.'
}

function ResultView({ result }: { result: Result }) {
  const cited = new Set(result.kind === 'answer' ? result.cited : [])
  return (
    <div className="space-y-4">
      {result.kind === 'answer' && result.answer && (
        <div className="rounded-xl border border-brand-500/20 bg-brand-50/50 p-4 dark:bg-brand-500/5">
          <Answer text={result.answer} />
          {result.trace && <TraceLine trace={result.trace} />}
        </div>
      )}
      {result.kind === 'answer' && result.reason && <p className="text-sm text-zinc-600 dark:text-zinc-400">{reasonText[result.reason]}</p>}
      {result.kind === 'search' && !result.onTopic && (
        <p className="text-sm text-zinc-600 dark:text-zinc-400">This does not look like a question about Prahari. The closest sections are below.</p>
      )}
      {result.sources.length === 0 ? (
        <p className="text-sm text-zinc-500">Nothing in the docs matches. Try other words.</p>
      ) : (
        <div>
          <p className="mb-2 text-xs font-semibold tracking-wide text-zinc-500 uppercase">Sources</p>
          <ol className="space-y-2">
            {result.sources.map((s) => (
              <SourceItem key={s.number} source={s} cited={cited.has(s.number)} />
            ))}
          </ol>
        </div>
      )}
    </div>
  )
}

function TraceLine({ trace }: { trace: Trace }) {
  const parts = [
    trace.provider && `provider ${trace.provider}`,
    trace.cache && `cache ${trace.cache}`,
    `${(trace.latencyMs / 1000).toFixed(1)} s`,
  ].filter(Boolean)
  return (
    <p className="mt-3 text-xs text-zinc-500">
      Through the gateway: {parts.join(' · ')} · <span className="font-mono">{trace.requestId}</span>
    </p>
  )
}

function SourceItem({ source, cited }: { source: AskSource; cited: boolean }) {
  const where = [source.title, ...source.headings].join(' › ')
  return (
    <li id={`ask-source-${source.number}`} className="scroll-mt-24">
      <a
        href={repoDocUrl(source.path, source.anchor)}
        target="_blank"
        rel="noreferrer"
        className={cn(
          'group block rounded-lg border px-3 py-2.5 transition-colors hover:border-brand-400',
          cited ? 'border-brand-500/40 bg-white dark:bg-zinc-900' : 'border-zinc-200 dark:border-zinc-800',
        )}
      >
        <span className="flex items-start gap-2 text-sm font-medium">
          <span className="mt-px font-mono text-xs text-brand-600 dark:text-brand-400">[{source.number}]</span>
          <span className="min-w-0 flex-1">{where}</span>
          <ArrowUpRight className="size-3.5 shrink-0 text-zinc-400 group-hover:text-brand-500" aria-hidden />
        </span>
        <span className="mt-1 block font-mono text-[11px] text-zinc-400">{source.path}</span>
        <span className="mt-1 block text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{source.excerpt}</span>
      </a>
    </li>
  )
}

/** Renders the model's short Markdown as text, never as HTML: paragraphs, "- " lists, `code`, **bold** and [n] citations. */
function Answer({ text }: { text: string }) {
  const blocks = text.split(/\n\s*\n/)
  return (
    <div className="space-y-2 text-sm leading-relaxed text-zinc-800 dark:text-zinc-200">
      {blocks.map((block, i) => {
        const lines = block.split('\n').filter((l) => l.trim())
        if (lines.length > 0 && lines.every((l) => /^\s*[-*]\s+/.test(l))) {
          return (
            <ul key={i} className="list-disc space-y-1 pl-5">
              {lines.map((l, j) => (
                <li key={j}>{inline(l.replace(/^\s*[-*]\s+/, ''))}</li>
              ))}
            </ul>
          )
        }
        return <p key={i}>{inline(lines.join(' '))}</p>
      })}
    </div>
  )
}

function inline(text: string): ReactNode[] {
  return text.split(/(\[\d+(?:,\s*\d+)*\]|`[^`]+`|\*\*[^*]+\*\*)/g).map((part, i) => {
    const citation = /^\[(\d+(?:,\s*\d+)*)\]$/.exec(part)
    if (citation) {
      return (
        <sup key={i} className="mx-0.5">
          {(citation[1] ?? '').split(/,\s*/).map((n, j) => (
            <a key={n} href={`#ask-source-${n}`} className="font-mono text-[11px] font-semibold text-brand-600 hover:underline dark:text-brand-400">
              {j > 0 ? ',' : ''}[{n}]
            </a>
          ))}
        </sup>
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
