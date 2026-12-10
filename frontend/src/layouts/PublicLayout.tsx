import { NavLink, Outlet } from 'react-router'
import { Logo } from '@/components/Logo'
import { ThemeToggle } from '@/components/ThemeToggle'
import { WakeUpBanner } from '@/components/WakeUpBanner'
import { cn } from '@/lib/cn'

const links = [
  { to: '/demo', label: 'Live demo' },
  { to: '/docs', label: 'Docs' },
  { to: '/app', label: 'Dashboard' },
]

export function PublicLayout() {
  return (
    <div className="flex min-h-screen flex-col">
      <WakeUpBanner />
      <header className="sticky top-0 z-20 border-b border-slate-200/70 bg-white/80 backdrop-blur dark:border-slate-800 dark:bg-slate-950/80">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between px-4 sm:px-6">
          <Logo />
          <nav className="flex items-center gap-1" aria-label="Main">
            {links.map((l) => (
              <NavLink
                key={l.to}
                to={l.to}
                className={({ isActive }) =>
                  cn(
                    'rounded-lg px-3 py-2 text-sm font-medium text-slate-600 hover:text-slate-900 dark:text-slate-300 dark:hover:text-white',
                    isActive && 'text-brand-700 dark:text-brand-400',
                  )
                }
              >
                {l.label}
              </NavLink>
            ))}
            <ThemeToggle />
          </nav>
        </div>
      </header>
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-slate-200 py-8 text-center text-sm text-slate-500 dark:border-slate-800">
        Prahari AI · open source under MIT · built by Jeevan Allu
      </footer>
    </div>
  )
}
