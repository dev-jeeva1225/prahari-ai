import { createContext } from 'react'

export type AskAiApi = { open: () => void }

export const AskAiContext = createContext<AskAiApi | null>(null)

/** "⌘K" on Apple devices, "Ctrl K" elsewhere: the shortcut that toggles the panel. */
export function shortcutLabel(): string {
  const platform = typeof navigator === 'undefined' ? '' : navigator.platform || navigator.userAgent
  return /Mac|iPhone|iPad/i.test(platform) ? '⌘K' : 'Ctrl K'
}
