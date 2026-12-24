import { BookOpen, LayoutDashboard, LogIn, Play, PlayCircle, Sparkles } from 'lucide-react'
import { use } from 'react'
import { Link, NavLink } from 'react-router'
import { AskAiContext } from '@/components/ask/askAiContext'
import { cn } from '@/lib/cn'

const item =
  'flex h-14 min-w-0 flex-1 cursor-pointer flex-col items-center justify-center gap-1 rounded-full text-[11px] font-medium whitespace-nowrap text-stone-300 transition-colors active:bg-white/10'

/**
 * Navigation for phones and tablets: a floating bar within thumb reach, with full-size touch
 * targets. From `lg` up the header has the same links. Juno is left out on the sign-in page.
 */
export function MobileDock({ signedIn, showJuno }: { signedIn: boolean; showJuno: boolean }) {
  const ask = use(AskAiContext)
  const link = ({ isActive }: { isActive: boolean }) => cn(item, isActive && 'bg-paper text-night')
  return (
    <nav
      aria-label="Quick"
      className="fixed inset-x-3 bottom-[max(0.75rem,env(safe-area-inset-bottom))] z-40 mx-auto flex max-w-md items-center gap-1 rounded-full bg-night p-1.5 shadow-[0_16px_40px_-12px_rgb(0_0_0/0.6)] ring-1 ring-white/15 [view-transition-name:site-dock] lg:hidden"
    >
      <NavLink to="/demo" viewTransition className={link}>
        <Play className="size-5" aria-hidden /> Demo
      </NavLink>
      <Link to="/#tour" viewTransition className={item}>
        <PlayCircle className="size-5" aria-hidden /> Tour
      </Link>
      {showJuno && ask && (
        <button type="button" onClick={ask.open} aria-haspopup="dialog" aria-label="Ask Juno about Prahari" className={cn(item, 'bg-signal-400 text-night active:bg-signal-300')}>
          <Sparkles className="size-5" aria-hidden /> Ask Juno
        </button>
      )}
      <NavLink to="/docs" viewTransition className={link}>
        <BookOpen className="size-5" aria-hidden /> Docs
      </NavLink>
      <NavLink to={signedIn ? '/app' : '/login'} viewTransition className={link}>
        {signedIn ? <LayoutDashboard className="size-5" aria-hidden /> : <LogIn className="size-5" aria-hidden />}
        {signedIn ? 'Dashboard' : 'Sign in'}
      </NavLink>
    </nav>
  )
}
