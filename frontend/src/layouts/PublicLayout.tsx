import { useEffect, useRef, useState, type CSSProperties } from 'react'
import { useMe } from '@/auth/useAuth'
import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { PlayCircle } from 'lucide-react'
import { GithubIcon } from '@/components/icons'
import { Logo } from '@/components/Logo'
import { MobileDock } from '@/components/MobileDock'
import { SiteFooter } from '@/components/SiteFooter'
import { SkipLink } from '@/components/SkipLink'
import { ThemeToggle } from '@/components/ThemeToggle'
import { WakeUpBanner } from '@/components/WakeUpBanner'
import { AskAiButton, AskAiProvider } from '@/components/ask/AskAi'
import { cn } from '@/lib/cn'
import { REPO_URL } from '@/lib/links'
import { usePageTitle } from '@/lib/usePageTitle'

const links = [
  { to: '/demo', label: 'Live demo' },
  { to: '/guide', label: 'Guide' },
  { to: '/docs', label: 'Docs' },
]

export function PublicLayout() {
  const [scrolled, setScrolled] = useState(false)
  const progress = useRef<HTMLDivElement>(null)
  const { pathname } = useLocation()
  usePageTitle(pathname)
  // Juno is on the public pages, but not on sign-in, where it would only distract.
  const showJuno = pathname !== '/login'
  // Signed out, or the backend still waking up: offer sign-in. The login page itself sends a
  // signed-in visitor on to the dashboard, so the label is never a dead end.
  const signedIn = Boolean(useMe().data)
  const account = signedIn ? { to: '/app', label: 'Dashboard' } : { to: '/login', label: 'Sign in' }

  useEffect(() => {
    const onScroll = () => {
      setScrolled(window.scrollY > 8)
      // Reading progress: written straight to the bar's style, so scrolling never re-renders the page.
      const room = document.documentElement.scrollHeight - window.innerHeight
      progress.current?.style.setProperty('scale', `${room > 0 ? Math.min(1, window.scrollY / room) : 0} 1`)
    }
    onScroll()
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  useEffect(() => {
    window.scrollTo({ top: 0 })
  }, [pathname])

  return (
    <AskAiProvider enabled={showJuno}>
    <div className="flex min-h-screen flex-col bg-paper text-stone-900 dark:bg-night dark:text-stone-100">
      <SkipLink />
      <WakeUpBanner />
      <header
        className={cn(
          'sticky top-0 z-30 border-b transition-[background-color,border-color,box-shadow] duration-300 [view-transition-name:site-header]',
          scrolled ? 'border-stone-300/80 bg-paper/85 backdrop-blur-md dark:border-white/10 dark:bg-night/85' : 'border-transparent bg-transparent',
        )}
      >
        <div
          ref={progress}
          className={cn(
            'pointer-events-none absolute inset-x-0 -bottom-px h-0.5 origin-left bg-gradient-to-r from-brand-500 via-brand-400 to-signal-400 transition-opacity duration-300',
            scrolled ? 'opacity-100' : 'opacity-0',
          )}
          style={{ scale: '0 1' }}
          aria-hidden
        />
        <div className="mx-auto flex h-16 max-w-7xl items-center justify-between gap-2 px-4 sm:px-6 lg:px-8">
          <Logo />
          {showJuno && <AskAiButton className="mr-auto ml-6 hidden lg:inline-flex" />}
          <nav className="flex items-center gap-0 sm:gap-1" aria-label="Main">
            <Link
              to="/#tour"
              viewTransition
              className="label-mono mr-2 hidden items-center gap-1.5 whitespace-nowrap rounded-full px-3 py-2.5 text-[11px] text-brand-700 transition-colors hover:text-brand-900 lg:inline-flex dark:text-brand-300 dark:hover:text-brand-200"
            >
              <PlayCircle className="size-3.5" aria-hidden /> Watch the tour
            </Link>
            {[...links, account].map((l, i) => (
              <NavLink
                key={l.to}
                to={l.to}
                viewTransition
                className={({ isActive }) =>
                  cn(
                    'label-mono relative isolate hidden whitespace-nowrap rounded-full px-3.5 py-2.5 text-[11px] text-stone-600 transition-colors hover:text-stone-950 lg:inline-flex dark:text-stone-400 dark:hover:text-white',
                    isActive && 'text-paper hover:text-paper dark:text-night dark:hover:text-night',
                  )
                }
              >
                {({ isActive }) => (
                  <>
                    {/* The active pill is its own element with a view-transition name, so it glides from link to link. */}
                    {isActive && <span className="absolute inset-0 -z-10 rounded-full bg-stone-900 [view-transition-name:nav-marker] dark:bg-paper" aria-hidden />}
                    {/* Labels get names too, and a class that paints them above the gliding pill. */}
                    <span style={{ viewTransitionName: `nav-label-${i}`, viewTransitionClass: 'nav-label' } as CSSProperties}>{l.label}</span>
                  </>
                )}
              </NavLink>
            ))}
            <a
              href={REPO_URL}
              target="_blank"
              rel="noreferrer"
              aria-label="Source code on GitHub"
              title="Source code on GitHub"
              className="ml-1 grid size-10 place-items-center rounded-full text-stone-500 transition-colors hover:bg-stone-200/70 hover:text-stone-900 dark:text-stone-400 dark:hover:bg-white/10 dark:hover:text-white"
            >
              <GithubIcon className="size-4" />
            </a>
            <ThemeToggle />
          </nav>
        </div>
      </header>
      <main id="main" tabIndex={-1} className="flex-1 outline-none">
        <Outlet />
      </main>
      <SiteFooter />
      <MobileDock signedIn={signedIn} showJuno={showJuno} />
    </div>
    </AskAiProvider>
  )
}
