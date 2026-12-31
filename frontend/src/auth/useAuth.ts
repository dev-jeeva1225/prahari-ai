import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { z } from 'zod'
import { api, ApiError } from '@/lib/api'
import { AuthOptionsSchema, MeSchema } from '@/lib/schemas'

export function useMe() {
  return useQuery({
    queryKey: ['me'],
    queryFn: async () => {
      try {
        return await api.get('/api/v1/auth/me', MeSchema)
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) return null
        throw e
      }
    },
    staleTime: 5 * 60_000,
    // A sleeping free-tier backend answers 5xx or not at all for about a minute. Keep trying for
    // ~3 minutes instead of treating that as "signed out". 4xx (other than 401) fails at once.
    retry: (failures, error) => !(error instanceof ApiError && error.status < 500) && failures < 14,
    retryDelay: (attempt) => Math.min(1000 * 2 ** attempt, 15_000),
  })
}

export function useLogin() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: { email: string; password: string }) => api.post('/api/v1/auth/login', MeSchema, input),
    onSuccess: (me) => qc.setQueryData(['me'], me),
  })
}

/** False only when the server says so, so the button does not disappear while the backend wakes up. */
export function useDemoEnabled() {
  const options = useQuery({
    queryKey: ['auth-options'],
    queryFn: () => api.get('/api/v1/auth/options', AuthOptionsSchema),
    staleTime: Infinity,
  })
  return options.data?.demoEnabled ?? true
}

export function useDemoLogin() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: () => api.post('/api/v1/auth/demo', MeSchema),
    onSuccess: (me) => qc.setQueryData(['me'], me),
  })
}

export function useLogout() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: async () => {
      try {
        await api.post('/api/v1/auth/logout', z.undefined())
      } catch (e) {
        // The session is already over, which is what signing out asks for.
        if (!(e instanceof ApiError && e.status === 401)) throw e
      }
    },
    onSuccess: () => {
      qc.clear()
      qc.setQueryData(['me'], null)
    },
  })
}
