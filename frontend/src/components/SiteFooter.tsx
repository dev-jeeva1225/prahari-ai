import { ArrowUpRight } from 'lucide-react'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { PAYSETU_URL, REPO_URL, repoDocUrl } from '@/lib/links'

const item = 'inline-flex items-center gap-1 py-2 text-stone-200 transition-colors hover:text-signal-400'

/** Footer of the public pages: where to go next. Dark in both themes. Below `lg` the dock floats over its bottom padding. */
export function SiteFooter() {
  return (
    <footer className="dark bg-night text-stone-100 ring-1 ring-white/10">
      <div className="mx-auto max-w-7xl px-4 pt-16 pb-28 sm:px-6 lg:px-8 lg:pb-8">
        <div className="grid grid-cols-2 gap-x-6 gap-y-10 md:grid-cols-[2fr_1fr_1fr_1fr]">
          <div className="col-span-2 md:col-span-1">
            <p className="max-w-sm font-display text-3xl leading-[1.1]">
              Prahari is Hindi for <em className="text-signal-400">guard</em>. It stands between your app and the LLM.
            </p>
          </div>
          <Column title="Try it">
            <li><Link to="/demo" viewTransition className={item}>Live demo</Link></li>
            <li><Link to="/login?demo=1" viewTransition className={item}>Demo dashboard</Link></li>
            <li><External href={PAYSETU_URL}>Example chatbot</External></li>
          </Column>
          <Column title="Learn">
            <li><Link to="/guide" viewTransition className={item}>User guide</Link></li>
            <li><Link to="/docs" viewTransition className={item}>Quickstart</Link></li>
            <li><Link to="/#tour" viewTransition className={item}>6-minute tour</Link></li>
            <li><External href={repoDocUrl('docs/ARCHITECTURE.md')}>Architecture</External></li>
          </Column>
          <Column title="Code">
            <li><External href={REPO_URL}>GitHub</External></li>
            <li><External href={repoDocUrl('README.md', 'measured-results')}>Measured results</External></li>
          </Column>
        </div>
        <p className="mt-14 flex flex-wrap justify-between gap-x-6 gap-y-1 border-t border-dashed border-white/20 pt-5 text-sm text-stone-400">
          <span>Built by Jeevan Allu</span>
          <span>Open source under MIT</span>
        </p>
      </div>
    </footer>
  )
}

function Column({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div>
      <h2 className="label-mono text-stone-400">{title}</h2>
      <ul className="mt-3 text-[15px]">{children}</ul>
    </div>
  )
}

function External({ href, children }: { href: string; children: ReactNode }) {
  return (
    <a href={href} target="_blank" rel="noreferrer" className={item}>
      {children} <ArrowUpRight className="size-3.5" aria-hidden />
    </a>
  )
}
