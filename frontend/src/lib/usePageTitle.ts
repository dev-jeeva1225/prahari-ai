import { useEffect } from 'react'

const SITE = 'Prahari AI'
/** The landing page keeps the descriptive title from index.html. */
const HOME = 'Prahari AI · LLM gateway with Indian PII masking and safe caching'

const titles: [RegExp, string][] = [
  [/^\/demo/, 'Live demo'],
  [/^\/docs/, 'Docs'],
  [/^\/guide/, 'User guide'],
  [/^\/login/, 'Sign in'],
  [/^\/app\/requests\/./, 'Request details'],
  [/^\/app\/requests/, 'Requests'],
  [/^\/app\/keys/, 'API keys & budgets'],
  [/^\/app\/policies/, 'Policies'],
  [/^\/app\/playground/, 'Playground'],
  [/^\/app/, 'Overview'],
]

/** Names the tab after the page, so history, bookmarks and screen readers can tell pages apart. */
export function usePageTitle(pathname: string) {
  useEffect(() => {
    const name = pathname === '/' ? null : (titles.find(([path]) => path.test(pathname))?.[1] ?? 'Page not found')
    document.title = name ? `${name} · ${SITE}` : HOME
  }, [pathname])
}
