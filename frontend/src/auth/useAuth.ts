import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { z } from 'zod'
import { api, ApiError } from '@/lib/api'
import { MeSchema } from '@/lib/schemas'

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
    retry: false,
  })
}

export function useLogin() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: { email: string; password: string }) => api.post('/api/v1/auth/login', MeSchema, input),
    onSuccess: (me) => qc.setQueryData(['me'], me),
  })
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
    mutationFn: () => api.post('/api/v1/auth/logout', z.undefined()),
    onSuccess: () => {
      qc.clear()
      qc.setQueryData(['me'], null)
    },
  })
}
