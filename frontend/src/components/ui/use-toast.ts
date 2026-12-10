import { createContext, useContext } from 'react'

export type ToastTone = 'success' | 'error' | 'info'

export interface ToastApi {
  toast: (t: { title: string; description?: string; tone?: ToastTone }) => void
}

export const ToastContext = createContext<ToastApi | null>(null)

/** Returns a no-op outside the provider so components stay testable in isolation. */
export function useToast(): ToastApi {
  return useContext(ToastContext) ?? { toast: () => {} }
}
