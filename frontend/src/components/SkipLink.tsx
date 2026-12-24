/** First stop for keyboard users: jumps past the navigation to `<main id="main">`. */
export function SkipLink() {
  return (
    <a
      href="#main"
      onClick={(e) => {
        e.preventDefault()
        document.getElementById('main')?.focus()
      }}
      className="fixed top-3 left-3 z-[60] -translate-y-20 rounded-full bg-stone-900 px-5 py-3 text-sm font-medium text-paper focus:translate-y-0 dark:bg-paper dark:text-night"
    >
      Skip to content
    </a>
  )
}
