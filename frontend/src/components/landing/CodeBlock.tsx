import { useState, type ReactNode } from 'react'
import { Check, Copy } from 'lucide-react'
import { cn } from '@/lib/cn'

const KEYWORDS = new Set([
  'from', 'import', 'const', 'let', 'var', 'await', 'async', 'for', 'in', 'print', 'new', 'return', 'if', 'else', 'true', 'false', 'None', 'null',
])

/** Tiny highlighter: comments, strings, keywords, numbers. Enough for short SDK snippets. */
function highlight(code: string): ReactNode[] {
  const out: ReactNode[] = []
  const re = /(#[^\n]*|\/\/[^\n]*)|("(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|`[^`]*`)|\b([A-Za-z_]+)\b|\b(\d+(?:\.\d+)?)\b/g
  let last = 0
  let m: RegExpExecArray | null
  let k = 0
  while ((m = re.exec(code)) !== null) {
    if (m.index > last) out.push(code.slice(last, m.index))
    if (m[1]) out.push(<span key={k++} className="text-zinc-500 italic">{m[1]}</span>)
    else if (m[2]) out.push(<span key={k++} className="text-emerald-300">{m[2]}</span>)
    else if (m[3] && KEYWORDS.has(m[3])) out.push(<span key={k++} className="text-violet-300">{m[3]}</span>)
    else if (m[4]) out.push(<span key={k++} className="text-amber-300">{m[4]}</span>)
    else out.push(m[0])
    last = re.lastIndex
  }
  if (last < code.length) out.push(code.slice(last))
  return out
}

export interface CodeTab {
  id: string
  label: string
  code: string
}

/** Dark code panel with language tabs and a copy button. Long lines scroll horizontally. */
export function CodeBlock({ tabs, className, title }: { tabs: CodeTab[]; className?: string; title?: string }) {
  const [active, setActive] = useState(tabs[0]?.id ?? '')
  const [copied, setCopied] = useState(false)
  const current = tabs.find((t) => t.id === active) ?? tabs[0]
  if (!current) return null

  async function copy() {
    try {
      await navigator.clipboard.writeText(current!.code)
      setCopied(true)
      setTimeout(() => setCopied(false), 1500)
    } catch {
      // Clipboard can be blocked (insecure context); the code is still selectable.
    }
  }

  return (
    <div
      className={cn(
        'dark overflow-hidden rounded-xl border border-zinc-800 bg-zinc-950 shadow-lift ring-1 ring-white/5 dark:shadow-none',
        className,
      )}
    >
      <div className="flex items-center justify-between gap-2 border-b border-white/10 bg-white/[0.03] px-3">
        <div className="flex min-w-0 items-center gap-3">
          <span className="hidden gap-1.5 sm:flex" aria-hidden>
            <span className="size-2.5 rounded-full bg-zinc-700" />
            <span className="size-2.5 rounded-full bg-zinc-700" />
            <span className="size-2.5 rounded-full bg-zinc-700" />
          </span>
          {tabs.length > 1 ? (
            <div role="tablist" aria-label={title ?? 'Language'} className="flex overflow-x-auto">
              {tabs.map((t) => (
                <button
                  key={t.id}
                  type="button"
                  role="tab"
                  aria-selected={t.id === current.id}
                  onClick={() => setActive(t.id)}
                  className={cn(
                    'relative cursor-pointer whitespace-nowrap px-3 py-3.5 text-[13px] font-medium transition-colors',
                    t.id === current.id ? 'text-white' : 'text-zinc-500 hover:text-zinc-300',
                  )}
                >
                  {t.label}
                  <span
                    className={cn(
                      'absolute inset-x-3 -bottom-px h-0.5 rounded-full bg-brand-400 transition-opacity',
                      t.id === current.id ? 'opacity-100' : 'opacity-0',
                    )}
                    aria-hidden
                  />
                </button>
              ))}
            </div>
          ) : (
            <span className="py-3 text-[13px] font-medium text-zinc-400">{current.label}</span>
          )}
        </div>
        <button
          type="button"
          onClick={copy}
          aria-label={copied ? 'Copied' : 'Copy code'}
          className="inline-flex shrink-0 cursor-pointer items-center gap-1.5 rounded-md px-2 py-1.5 text-xs font-medium text-zinc-400 transition-colors hover:bg-white/10 hover:text-white"
        >
          {copied ? <Check className="size-3.5 text-emerald-400" aria-hidden /> : <Copy className="size-3.5" aria-hidden />}
          {copied ? 'Copied' : 'Copy'}
        </button>
      </div>
      <pre className="overflow-x-auto p-5 font-mono text-[13px] leading-relaxed text-zinc-100" tabIndex={0}>
        <code>{highlight(current.code)}</code>
      </pre>
    </div>
  )
}
