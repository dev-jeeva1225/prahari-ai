import { Activity, BookOpen, BookOpenText, Eye, Gauge, KeyRound, LogIn, LogOut, MessagesSquare, ShieldHalf } from 'lucide-react'
import { Navigate, NavLink, Outlet, useLocation } from 'react-router'
import { useEffect, useState } from 'react'
import { useLogout, useMe } from '@/auth/useAuth'
import { Logo } from '@/components/Logo'
import { SkipLink } from '@/components/SkipLink'
import { ThemeToggle } from '@/components/ThemeToggle'
import { WakeUpBanner } from '@/components/WakeUpBanner'
import { Badge, ErrorState, IconButton, Skeleton } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'
import { usePageTitle } from '@/lib/usePageTitle'

const nav = [
  { to: '/app', label: 'Overview', short: 'Overview', icon: Gauge, end: true },
  { to: '/app/requests', label: 'Requests', short: 'Requests', icon: Activity },
  { to: '/app/keys', label: 'API keys & budgets', short: 'Keys', icon: KeyRound },
  { to: '/app/policies', label: 'Policies', short: 'Policies', icon: ShieldHalf },
  { to: '/app/playground', label: 'Playground', short: 'Playground', icon: MessagesSquare },
]

export function AppLayout() {
  const me = useMe()
  const logout = useLogout()
  // Where a signed-out visitor goes. One redirect below reads it: clearing the user re-renders this
  // layout at once, so a separate navigate() after sign-out could lose the race and never run.
  const [exitTo, setExitTo] = useState('/login')
  const { pathname } = useLocation()
  usePageTitle(pathname)

  useEffect(() => {
    window.scrollTo({ top: 0 })
  }, [pathname])

  if (me.isPending) {
    return (
      <div className="flex min-h-screen flex-col">
        <WakeUpBanner />
        <div className="flex flex-1">
          <div className="hidden w-64 border-r border-zinc-200 p-5 md:block dark:border-zinc-800">
            <Skeleton className="h-8 w-32" />
            <div className="mt-8 space-y-2">
              {Array.from({ length: 5 }, (_, i) => (
                <Skeleton key={i} className="h-9 w-full" />
              ))}
            </div>
          </div>
          <div className="flex-1 p-8">
            <Skeleton className="h-8 w-48" />
            <Skeleton className="mt-6 h-32 w-full" />
          </div>
        </div>
      </div>
    )
  }
  // Only a real 401 (data === null) means signed out. Any other failure is the backend being
  // unreachable: say so instead of sending a signed-in user to the login page.
  if (me.isError) {
    return (
      <div className="flex min-h-screen flex-col">
        <WakeUpBanner />
        <div className="mx-auto mt-24 w-full max-w-md px-4">
          <ErrorState error={me.error} onRetry={() => void me.refetch()} />
        </div>
      </div>
    )
  }
  if (!me.data) return <Navigate to={exitTo} replace />

  const initials = me.data.email.slice(0, 2).toUpperCase()

  // The login page sends signed-in users straight back, so the demo session ends first. The
  // admin then returns to the page they were on.
  function switchToAdmin() {
    signOut(`/login?next=${encodeURIComponent(pathname)}`)
  }

  function signOut(to: string) {
    setExitTo(to)
    logout.mutate(undefined, { onError: () => setExitTo('/login') })
  }

  return (
    <div className="flex min-h-screen flex-col">
      <SkipLink />
      <WakeUpBanner />
      <div className="flex flex-1">
        <aside className="sticky top-0 hidden h-screen [view-transition-name:app-sidebar] w-64 shrink-0 flex-col border-r border-zinc-200/80 bg-white/60 px-3 py-5 backdrop-blur md:flex dark:border-zinc-800/80 dark:bg-zinc-950/60">
          <div className="px-2">
            <Logo />
          </div>
          <nav className="mt-8 flex flex-1 flex-col gap-0.5" aria-label="Dashboard">
            <p className="mb-1 px-3 text-[11px] font-semibold uppercase tracking-wider text-zinc-400">Gateway</p>
            {nav.map(({ to, label, icon: Icon, end }) => (
              <NavLink
                key={to}
                to={to}
                end={end}
                viewTransition
                className={({ isActive }) =>
                  cn(
                    'group relative flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800/60 dark:hover:text-white',
                    isActive &&
                      'bg-brand-50 text-brand-700 hover:bg-brand-50 hover:text-brand-700 dark:bg-brand-500/10 dark:text-brand-300 dark:hover:bg-brand-500/10 dark:hover:text-brand-300',
                  )
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      className={cn(
                        'absolute inset-y-1.5 left-0 w-0.5 rounded-full bg-brand-500 transition-opacity',
                        // The active rail carries a view-transition name, so it slides to the new item on navigation.
                        isActive ? 'opacity-100 [view-transition-name:app-rail]' : 'opacity-0',
                      )}
                      aria-hidden
                    />
                    <Icon className="size-4 transition-transform group-hover:scale-110" aria-hidden />
                    {label}
                  </>
                )}
              </NavLink>
            ))}
            <p className="mb-1 mt-6 px-3 text-[11px] font-semibold uppercase tracking-wider text-zinc-400">Resources</p>
            <NavLink
              to="/guide"
              className="group flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800/60 dark:hover:text-white"
            >
              <BookOpenText className="size-4 transition-transform group-hover:scale-110" aria-hidden />
              User guide
            </NavLink>
            <NavLink
              to="/docs"
              className="group flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800/60 dark:hover:text-white"
            >
              <BookOpen className="size-4 transition-transform group-hover:scale-110" aria-hidden />
              Docs
            </NavLink>
            <NavLink
              to="/demo"
              className="group flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium text-zinc-600 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800/60 dark:hover:text-white"
            >
              <Eye className="size-4 transition-transform group-hover:scale-110" aria-hidden />
              Live demo
            </NavLink>
          </nav>
          <div className="rounded-xl border border-zinc-200/80 bg-white p-3 dark:border-zinc-800 dark:bg-zinc-900/60">
            <div className="flex items-center gap-3">
              <span className="grid size-8 shrink-0 place-items-center rounded-full bg-gradient-to-br from-brand-400 to-accent-500 text-xs font-semibold text-white">
                {initials}
              </span>
              <div className="min-w-0">
                <p className="truncate text-sm font-medium">{me.data.email}</p>
                <Badge tone={me.data.canWrite ? 'green' : 'amber'} dot className="mt-0.5">
                  {me.data.canWrite ? me.data.role : 'Read-only demo'}
                </Badge>
              </div>
            </div>
            {!me.data.canWrite && (
              <button
                type="button"
                onClick={switchToAdmin}
                disabled={logout.isPending}
                className="mt-3 inline-flex w-full cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-zinc-200 px-3 py-1.5 text-xs font-medium text-zinc-700 transition-colors hover:border-brand-300 hover:bg-brand-50 hover:text-brand-700 disabled:opacity-50 dark:border-zinc-700 dark:text-zinc-300 dark:hover:border-brand-500/50 dark:hover:bg-brand-500/10 dark:hover:text-brand-300"
              >
                <LogIn className="size-3.5" aria-hidden /> Sign in as admin
              </button>
            )}
            <div className="mt-2 flex justify-end gap-0.5 border-t border-zinc-100 pt-2 dark:border-zinc-800">
              <ThemeToggle />
              <IconButton label="Sign out" onClick={() => signOut('/')}>
                <LogOut className="size-4" aria-hidden />
              </IconButton>
            </div>
          </div>
        </aside>

        <div className="flex min-w-0 flex-1 flex-col">
          <header className="glass sticky top-0 z-30 flex items-center justify-between border-b border-zinc-200/70 px-4 py-3 [view-transition-name:app-mobile-header] md:hidden dark:border-zinc-800/80">
            <Logo />
            <div className="flex items-center">
              <ThemeToggle />
              <IconButton label="Sign out" onClick={() => signOut('/')}>
                <LogOut className="size-4" aria-hidden />
              </IconButton>
            </div>
          </header>
          {!me.data.canWrite && (
            <section aria-label="Demo notice" className="border-b border-amber-200/70 bg-amber-50/80 px-4 py-2 text-sm text-amber-900 sm:px-8 dark:border-amber-500/20 dark:bg-amber-500/[0.07] dark:text-amber-200">
              <span className="mr-2 inline-flex items-center gap-1.5 font-medium">
                <Eye className="size-3.5" aria-hidden /> Read-only demo.
              </span>
              Run the{' '}
              <NavLink className="font-medium underline decoration-amber-400/60 underline-offset-2 hover:decoration-amber-500" to="/demo">
                live demo
              </NavLink>{' '}
              to generate traffic and watch it arrive here.{' '}
              {/* From `md` up the sidebar has this button. */}
              <span className="whitespace-nowrap md:hidden">
                Admin?{' '}
                <button
                  type="button"
                  onClick={switchToAdmin}
                  disabled={logout.isPending}
                  className="cursor-pointer font-medium underline decoration-amber-400/60 underline-offset-2 hover:decoration-amber-500 disabled:opacity-50"
                >
                  Sign in
                </button>
              </span>
            </section>
          )}
          <main id="main" tabIndex={-1} className="outline-none mx-auto w-full max-w-7xl flex-1 px-4 pb-28 pt-8 sm:px-8 md:pb-12">
            <Outlet />
          </main>
        </div>
      </div>

      {/* Mobile: labelled bottom tab bar, like native apps. */}
      <nav
        aria-label="Dashboard (mobile)"
        className="[view-transition-name:app-tabbar] glass fixed inset-x-0 bottom-0 z-30 grid grid-cols-5 border-t border-zinc-200/70 pb-[env(safe-area-inset-bottom)] md:hidden dark:border-zinc-800/80"
      >
        {nav.map(({ to, short, icon: Icon, end }) => (
          <NavLink
            key={to}
            to={to}
            end={end}
            viewTransition
            className={({ isActive }) =>
              cn(
                'flex flex-col items-center gap-1 py-2.5 text-[11px] font-medium text-zinc-500 transition-colors dark:text-zinc-400',
                isActive && 'text-brand-700 dark:text-brand-300',
              )
            }
          >
            <Icon className="size-5" aria-hidden />
            {short}
          </NavLink>
        ))}
      </nav>
    </div>
  )
}
