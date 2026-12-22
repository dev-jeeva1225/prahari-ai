import { useEffect, useState } from 'react'
import { useMe } from '@/auth/useAuth'
import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { ArrowUpRight, PlayCircle } from 'lucide-react'
import { GithubIcon } from '@/components/icons'
import { Logo } from '@/components/Logo'
import { ThemeToggle } from '@/components/ThemeToggle'
import { WakeUpBanner } from '@/components/WakeUpBanner'
import { AskAiButton, AskAiProvider } from '@/components/ask/AskAi'
import { cn } from '@/lib/cn'
import { REPO_URL } from '@/lib/links'

const links = [
  { to: '/demo', label: 'Live demo' },
  { to: '/docs', label: 'Docs' },
]

export function PublicLayout() {
  const [scrolled, setScrolled] = useState(false)
  const [pastHero, setPastHero] = useState(false)
  const { pathname } = useLocation()
  // Signed out, or the backend still waking up: offer sign-in. The login page itself sends a
  // signed-in visitor on to the dashboard, so the label is never a dead end.
  const signedIn = Boolean(useMe().data)
  const account = signedIn ? { to: '/app', label: 'Dashboard' } : { to: '/login', label: 'Sign in' }

  useEffect(() => {
    const onScroll = () => {
      setScrolled(window.scrollY > 8)
      setPastHero(window.scrollY > window.innerHeight * 0.8)
    }
    onScroll()
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  useEffect(() => {
    window.scrollTo({ top: 0 })
  }, [pathname])

  return (
    // Juno is on the public pages, but not on sign-in, where it would only distract. On the
    // landing page's first screen the header button is enough: "Run the live demo" stays the main action.
    <AskAiProvider showLauncher={pathname !== '/login'} launcherOnDesktop={pathname !== '/' || pastHero}>
    <div className="flex min-h-screen flex-col bg-paper text-stone-900 dark:bg-night dark:text-stone-100">
      <WakeUpBanner />
      <header
        className={cn(
          'sticky top-0 z-30 border-b transition-[background-color,border-color,box-shadow] duration-300',
          scrolled ? 'border-stone-300/80 bg-paper/85 backdrop-blur-md dark:border-white/10 dark:bg-night/85' : 'border-transparent bg-transparent',
        )}
      >
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-2 px-4 sm:px-6 lg:px-8">
          <Logo />
          {pathname !== '/login' && <AskAiButton className="mr-auto ml-6 hidden lg:inline-flex" />}
          <nav className="flex items-center gap-0 sm:gap-1" aria-label="Main">
            <Link
              to="/#tour"
              className="label-mono mr-2 hidden items-center gap-1.5 whitespace-nowrap border-b border-brand-600/60 pb-0.5 text-[11px] text-brand-700 transition-colors hover:border-brand-800 hover:text-brand-900 sm:inline-flex dark:border-brand-300/60 dark:text-brand-300 dark:hover:text-brand-200"
            >
              <PlayCircle className="size-3.5" aria-hidden /> Watch the tour
            </Link>
            {[...links, account].map((l) => (
              <NavLink
                key={l.to}
                to={l.to}
                className={({ isActive }) =>
                  cn(
                    'label-mono whitespace-nowrap rounded-full px-2 py-1.5 text-[10.5px] tracking-[0.06em] sm:px-3 sm:text-[11px] sm:tracking-[0.16em] text-stone-600 transition-colors hover:text-stone-950 sm:px-3 dark:text-stone-400 dark:hover:text-white',
                    isActive && 'bg-stone-900 text-paper hover:text-paper dark:bg-paper dark:text-night dark:hover:text-night',
                  )
                }
              >
                {l.label}
              </NavLink>
            ))}
            <a
              href={REPO_URL}
              target="_blank"
              rel="noreferrer"
              aria-label="Source code on GitHub"
              title="Source code on GitHub"
              className="ml-1 hidden size-9 place-items-center rounded-lg text-stone-500 transition-colors hover:bg-stone-200/70 hover:text-stone-900 sm:grid dark:text-stone-400 dark:hover:bg-white/10 dark:hover:text-white"
            >
              <GithubIcon className="size-4" />
            </a>
            <ThemeToggle />
          </nav>
        </div>
      </header>
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-stone-300/80 dark:border-white/10">
        <div className="mx-auto flex max-w-7xl flex-col items-center justify-between gap-4 px-4 py-8 text-sm text-stone-500 sm:flex-row sm:px-6 lg:px-8">
          <div className="flex items-center gap-3">
            <Logo />
            <span className="hidden text-stone-400 sm:inline">·</span>
            <span>Open source under MIT. Built by Jeevan Allu.</span>
          </div>
          <div className="flex items-center gap-5">
            <NavLink to="/demo" className="transition-colors hover:text-stone-900 dark:hover:text-white">Demo</NavLink>
            <NavLink to="/docs" className="transition-colors hover:text-stone-900 dark:hover:text-white">Docs</NavLink>
            <a href={REPO_URL} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 transition-colors hover:text-stone-900 dark:hover:text-white">
              GitHub <ArrowUpRight className="size-3.5" aria-hidden />
            </a>
          </div>
        </div>
      </footer>
    </div>
    </AskAiProvider>
  )
}
