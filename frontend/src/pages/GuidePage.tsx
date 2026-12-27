import { ArrowUp, Download, Info, KeyRound, ListTree, PlayCircle, TriangleAlert } from 'lucide-react'
import { Children, isValidElement, useEffect, type ComponentProps, type ReactNode } from 'react'
import Markdown, { type Components } from 'react-markdown'
import { Link, useLocation, useSearchParams } from 'react-router'
import remarkGfm from 'remark-gfm'
import { CopyButton } from '@/components/CopyButton'
import { buttonVariants } from '@/components/ui/button-variants'
import guide from '@/content/user-guide.md?raw'
import { useActiveSection } from '@/hooks/useActiveSection'
import { cn } from '@/lib/cn'
import { slug, splitGuide } from '@/lib/guide'
import { SITE_URL } from '@/lib/links'

const PDF = '/prahari-ai-user-guide.pdf'
const { intro, chapters } = splitGuide(guide)
const chapterIds = chapters.map((c) => c.id)
const plugins = [remarkGfm]

function textOf(node: ReactNode): string {
  return Children.toArray(node)
    .map((n) => (isValidElement<{ children?: ReactNode }>(n) ? textOf(n.props.children) : String(n)))
    .join('')
}

const callouts = {
  'Try it live': { icon: PlayCircle, tone: 'border-brand-500/30 bg-brand-50 text-brand-900 dark:bg-brand-500/10 dark:text-brand-100' },
  Admin: { icon: KeyRound, tone: 'border-sky-500/30 bg-sky-50 text-sky-900 dark:bg-sky-500/10 dark:text-sky-100' },
  Important: { icon: TriangleAlert, tone: 'border-amber-500/40 bg-amber-50 text-amber-900 dark:bg-amber-500/10 dark:text-amber-100' },
}

const linkStyle = 'font-medium text-brand-700 underline decoration-brand-500/40 underline-offset-2 hover:decoration-brand-500 dark:text-brand-300'

/** A quote that starts with a known label in bold becomes a coloured note. */
function Callout({ children }: ComponentProps<'blockquote'>) {
  const label = Object.entries(callouts).find(([name]) => textOf(children).trim().startsWith(name))
  const { icon: Icon, tone } = label?.[1] ?? { icon: Info, tone: 'border-zinc-300 bg-zinc-50 dark:border-zinc-700 dark:bg-zinc-900' }
  return (
    <div role="note" className={cn('my-4 flex gap-3 rounded-xl border px-4 py-3 text-[15px] break-inside-avoid [&_a]:text-inherit [&_p]:my-0', tone)}>
      <Icon className="mt-1 size-4 shrink-0" aria-hidden />
      <div className="min-w-0">{children}</div>
    </div>
  )
}

function CodeSample({ children }: ComponentProps<'pre'>) {
  const code = textOf(children).replace(/\n$/, '')
  return (
    <div className="relative my-4 break-inside-avoid">
      <pre tabIndex={0} className="overflow-x-auto rounded-xl bg-night p-4 pr-24 font-mono text-[13px] leading-relaxed text-stone-100 ring-1 ring-white/10 print:pr-4 print:text-[11px] print:whitespace-pre-wrap">
        <code>{code}</code>
      </pre>
      <div className="dark absolute top-2 right-2 print:hidden">
        <CopyButton value={code} />
      </div>
    </div>
  )
}

/** How each Markdown element looks. `pdf` makes site links absolute, because a PDF has no site around it. */
function componentsFor(pdf: boolean): Components {
  return {
    h3: ({ children }) => {
      const id = slug(textOf(children))
      return (
        <h3 id={id} className="mt-10 mb-3 scroll-mt-24 break-after-avoid text-xl font-semibold tracking-tight">
          <a href={`#${id}`} className="hover:underline">{children}</a>
        </h3>
      )
    },
    p: ({ children }) => <p className="my-3 leading-relaxed text-pretty print:text-[14px]">{children}</p>,
    ul: ({ children }) => <ul className="my-3 list-disc space-y-1.5 pl-6 leading-relaxed marker:text-brand-500">{children}</ul>,
    ol: ({ children }) => <ol className="my-4 list-decimal space-y-2 pl-6 leading-relaxed marker:font-semibold marker:text-brand-700 dark:marker:text-brand-300">{children}</ol>,
    a: ({ href = '', children }) => {
      if (href.startsWith('#')) return <a href={href} className={linkStyle}>{children}</a>
      if (href.startsWith('/')) {
        return pdf ? <a href={SITE_URL + href} className={linkStyle}>{children}</a> : <Link to={href} className={linkStyle}>{children}</Link>
      }
      return <a href={href} target="_blank" rel="noreferrer" className={linkStyle}>{children}</a>
    },
    img: ({ src, alt }) => (
      <img
        src={typeof src === 'string' ? src : undefined}
        alt={alt}
        width={1280}
        height={800}
        loading={pdf ? 'eager' : 'lazy'}
        className="my-6 block h-auto w-full break-inside-avoid rounded-xl border border-zinc-200 shadow-lift dark:border-zinc-700 print:mx-auto print:w-3/4 print:shadow-none"
      />
    ),
    blockquote: Callout,
    pre: CodeSample,
    code: ({ children }) => (
      <code className="rounded bg-zinc-200/60 px-1.5 py-0.5 font-mono text-[0.85em] break-words dark:bg-zinc-800">{children}</code>
    ),
    table: ({ children }) => (
      <div tabIndex={0} role="region" aria-label="Table" className="my-5 overflow-x-auto rounded-xl border border-zinc-200 bg-white print:overflow-visible dark:border-zinc-800 dark:bg-zinc-900/60">
        <table className="w-full text-left text-sm max-sm:min-w-[34rem]">{children}</table>
      </div>
    ),
    thead: ({ children }) => <thead className="border-b border-zinc-200 bg-zinc-50 text-zinc-600 dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-400">{children}</thead>,
    tr: ({ children }) => <tr className="break-inside-avoid border-b border-zinc-100 last:border-0 dark:border-zinc-800">{children}</tr>,
    th: ({ children }) => <th scope="col" className="px-4 py-2.5 font-semibold">{children}</th>,
    td: ({ children }) => <td className="px-4 py-2.5 align-top leading-relaxed">{children}</td>,
  }
}

const onSite = componentsFor(false)
const inPdf = componentsFor(true)

/** The end-to-end manual, from `content/user-guide.md`. `scripts/build-user-guide-pdf.sh` prints this page to the PDF. */
export function GuidePage() {
  const pdf = useSearchParams()[0].has('pdf')
  const { hash } = useLocation()
  const active = useActiveSection(chapterIds)
  const components = pdf ? inPdf : onSite

  // The page loads after the browser has looked for the anchor, so go there once it exists.
  useEffect(() => {
    if (hash) document.getElementById(decodeURIComponent(hash.slice(1)))?.scrollIntoView()
  }, [hash])

  // Paper is white: print in the light theme, whatever theme is on screen.
  useEffect(() => {
    const root = document.documentElement
    const wasDark = root.classList.contains('dark')
    const light = () => root.classList.remove('dark')
    const restore = () => root.classList.toggle('dark', wasDark)
    if (pdf) light()
    window.addEventListener('beforeprint', light)
    window.addEventListener('afterprint', restore)
    return () => {
      window.removeEventListener('beforeprint', light)
      window.removeEventListener('afterprint', restore)
    }
  }, [pdf])

  return (
    <div className="mx-auto grid max-w-7xl gap-10 px-4 py-12 sm:px-6 sm:py-16 lg:grid-cols-[15rem_minmax(0,1fr)] lg:px-8 xl:gap-16 print:block print:p-0">
      <aside className="hidden lg:block print:hidden">
        <nav aria-label="Chapters" className="sticky top-24 max-h-[calc(100vh-8rem)] overflow-y-auto">
          <p className="mb-3 text-xs font-semibold tracking-wide text-zinc-500 uppercase">Chapters</p>
          <ol className="space-y-0.5 border-l border-zinc-200 dark:border-zinc-800">
            {chapters.map((c) => (
              <li key={c.id}>
                <a
                  href={`#${c.id}`}
                  aria-current={active === c.id ? 'location' : undefined}
                  className={cn(
                    '-ml-px block border-l-2 py-1.5 pl-4 text-sm transition-colors',
                    active === c.id
                      ? 'border-brand-500 font-medium text-brand-700 dark:text-brand-300'
                      : 'border-transparent text-zinc-500 hover:border-zinc-300 hover:text-zinc-900 dark:hover:border-zinc-600 dark:hover:text-zinc-100',
                  )}
                >
                  {c.title}
                </a>
              </li>
            ))}
          </ol>
        </nav>
      </aside>

      <article className="max-w-3xl min-w-0 print:max-w-none">
        <h1 id="top" className="scroll-mt-24 font-display text-5xl tracking-tight sm:text-6xl">Prahari AI user guide</h1>
        <div className="mt-5 text-zinc-700 dark:text-zinc-300">
          <Markdown remarkPlugins={plugins} components={components}>{intro}</Markdown>
        </div>
        <a href={PDF} download className={cn(buttonVariants({ size: 'lg' }), 'mt-4 print:hidden')}>
          <Download className="size-4" aria-hidden /> Download PDF
        </a>

        <details className="mt-8 rounded-xl border border-zinc-200 bg-white p-4 lg:hidden print:hidden dark:border-zinc-800 dark:bg-zinc-900/60">
          <summary className="flex cursor-pointer items-center gap-2 font-medium"><ListTree className="size-4" aria-hidden /> Chapters</summary>
          <ChapterList />
        </details>
        <nav aria-label="Contents" className="hidden print:block">
          <h2 className="mt-8 text-lg font-semibold">Contents</h2>
          <ChapterList />
        </nav>

        {chapters.map((c) => (
          <section key={c.id} aria-labelledby={c.id} className="mt-16 border-t border-zinc-200 pt-10 text-zinc-800 dark:border-zinc-800 dark:text-zinc-200 print:mt-8 print:pt-6 print:first-of-type:mt-0 print:first-of-type:break-before-page print:first-of-type:border-0">
            <h2 id={c.id} className="mb-4 scroll-mt-24 break-after-avoid font-display text-4xl tracking-tight text-zinc-950 dark:text-white">{c.title}</h2>
            <Markdown remarkPlugins={plugins} components={components}>{c.body}</Markdown>
          </section>
        ))}

        <a href="#top" className={cn(buttonVariants({ variant: 'secondary' }), 'mt-14 print:hidden')}>
          <ArrowUp className="size-4" aria-hidden /> Back to top
        </a>
      </article>
    </div>
  )
}

function ChapterList() {
  return (
    <ol className="mt-3 list-decimal space-y-1 pl-6 text-[15px] print:columns-2">
      {chapters.map((c) => (
        <li key={c.id}><a href={`#${c.id}`} className="inline-block py-1 hover:underline">{c.title}</a></li>
      ))}
    </ol>
  )
}
