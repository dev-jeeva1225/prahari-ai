import { Moon, Sun } from 'lucide-react'
import { useEffect, useState, type MouseEvent } from 'react'
import { flushSync } from 'react-dom'
import { prefersReducedMotion } from '@/components/motion/motion'
import { IconButton } from '@/components/ui/primitives'

function initialTheme(): 'light' | 'dark' {
  const saved = localStorage.getItem('theme')
  if (saved === 'light' || saved === 'dark') return saved
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

export function ThemeToggle() {
  const [theme, setTheme] = useState(initialTheme)

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark')
    localStorage.setItem('theme', theme)
  }, [theme])

  function toggle(e: MouseEvent<HTMLButtonElement>) {
    const next = theme === 'dark' ? 'light' : 'dark'
    const root = document.documentElement
    if (!document.startViewTransition || prefersReducedMotion()) return setTheme(next)
    const r = e.currentTarget.getBoundingClientRect()
    root.style.setProperty('--wipe-x', `${r.left + r.width / 2}px`)
    root.style.setProperty('--wipe-y', `${r.top + r.height / 2}px`)
    root.classList.add('theme-wipe')
    const wipe = document.startViewTransition(() => {
      flushSync(() => setTheme(next))
      // The effect above runs after paint; the snapshot needs the class now.
      root.classList.toggle('dark', next === 'dark')
    })
    void wipe.finished.finally(() => root.classList.remove('theme-wipe'))
  }

  return (
    <IconButton
      label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
      onClick={toggle}
    >
      <span key={theme} className="animate-[scale-in_0.25s_var(--ease-out-expo)_both]">
        {theme === 'dark' ? <Sun className="size-4" aria-hidden /> : <Moon className="size-4" aria-hidden />}
      </span>
    </IconButton>
  )
}
