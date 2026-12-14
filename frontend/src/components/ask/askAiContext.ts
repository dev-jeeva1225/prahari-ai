import { createContext, use } from 'react'

export type AskAiApi = { open: () => void }

export const AskAiContext = createContext<AskAiApi | null>(null)

/** Opens the Ask AI panel, for example from a button on the docs page. */
export function useAskAi(): AskAiApi {
  const api = use(AskAiContext)
  if (!api) throw new Error('useAskAi must be used inside AskAiProvider')
  return api
}

/** "⌘K" on Apple devices, "Ctrl K" elsewhere: the shortcut that toggles the panel. */
export function shortcutLabel(): string {
  const platform = typeof navigator === 'undefined' ? '' : navigator.platform || navigator.userAgent
  return /Mac|iPhone|iPad/i.test(platform) ? '⌘K' : 'Ctrl K'
}
