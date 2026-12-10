import { Activity, BookOpen, Gauge, KeyRound, LogOut, MessagesSquare, ShieldHalf } from 'lucide-react'
import { Navigate, NavLink, Outlet, useNavigate } from 'react-router'
import { useLogout, useMe } from '@/auth/useAuth'
import { Logo } from '@/components/Logo'
import { ThemeToggle } from '@/components/ThemeToggle'
import { WakeUpBanner } from '@/components/WakeUpBanner'
import { Badge, Skeleton } from '@/components/ui/primitives'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/cn'

const nav = [
  { to: '/app', label: 'Overview', icon: Gauge, end: true },
  { to: '/app/requests', label: 'Requests', icon: Activity },
  { to: '/app/keys', label: 'API keys & budgets', icon: KeyRound },
  { to: '/app/policies', label: 'Policies', icon: ShieldHalf },
  { to: '/app/playground', label: 'Playground', icon: MessagesSquare },
  { to: '/docs', label: 'Docs', icon: BookOpen },
]

export function AppLayout() {
  const me = useMe()
  const logout = useLogout()
  const navigate = useNavigate()

  if (me.isPending) {
    return (
      <div className="p-8">
        <Skeleton className="h-8 w-48" />
      </div>
    )
  }
  if (!me.data) return <Navigate to="/login" replace />

  return (
    <div className="flex min-h-screen flex-col">
      <WakeUpBanner />
      <div className="flex flex-1">
        <aside className="hidden w-64 shrink-0 flex-col border-r border-slate-200 bg-white px-4 py-5 md:flex dark:border-slate-800 dark:bg-slate-900">
          <Logo to="/app" />
          <nav className="mt-8 flex flex-1 flex-col gap-1" aria-label="Dashboard">
            {nav.map(({ to, label, icon: Icon, end }) => (
              <NavLink
                key={to}
                to={to}
                end={end}
                className={({ isActive }) =>
                  cn(
                    'flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800',
                    isActive && 'bg-brand-50 text-brand-700 hover:bg-brand-50 dark:bg-brand-900/40 dark:text-brand-300',
                  )
                }
              >
                <Icon className="size-4" aria-hidden />
                {label}
              </NavLink>
            ))}
          </nav>
          <div className="border-t border-slate-200 pt-4 dark:border-slate-800">
            <p className="truncate text-sm font-medium">{me.data.email}</p>
            <div className="mt-2 flex items-center justify-between">
              <Badge tone={me.data.canWrite ? 'green' : 'amber'}>{me.data.canWrite ? me.data.role : 'Read-only demo'}</Badge>
              <div className="flex">
                <ThemeToggle />
                <Button
                  variant="ghost"
                  size="sm"
                  aria-label="Sign out"
                  onClick={() => logout.mutate(undefined, { onSuccess: () => navigate('/') })}
                >
                  <LogOut className="size-4" />
                </Button>
              </div>
            </div>
          </div>
        </aside>
        <div className="flex min-w-0 flex-1 flex-col">
          <header className="flex items-center justify-between border-b border-slate-200 bg-white px-4 py-3 md:hidden dark:border-slate-800 dark:bg-slate-900">
            <Logo to="/app" />
            <nav className="flex gap-1 overflow-x-auto" aria-label="Dashboard (mobile)">
              {nav.slice(0, 5).map(({ to, icon: Icon, end, label }) => (
                <NavLink key={to} to={to} end={end} aria-label={label} className="rounded-lg p-2 text-slate-600 dark:text-slate-300">
                  <Icon className="size-4" />
                </NavLink>
              ))}
            </nav>
          </header>
          {!me.data.canWrite && (
            <div className="border-b border-amber-200 bg-amber-50 px-6 py-2 text-sm text-amber-900 dark:border-amber-900 dark:bg-amber-950 dark:text-amber-200">
              You are viewing the shared demo tenant in read-only mode. Run the <NavLink className="font-medium underline" to="/demo">live demo</NavLink> to generate traffic and watch it arrive here.
            </div>
          )}
          <main className="mx-auto w-full max-w-7xl flex-1 px-4 py-8 sm:px-8">
            <Outlet />
          </main>
        </div>
      </div>
    </div>
  )
}
