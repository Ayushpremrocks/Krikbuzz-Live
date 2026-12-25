import { useQuery } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'

export interface Health {
  status: string
}

export function useHealth() {
  return useQuery({
    queryKey: ['health'],
    queryFn: () => apiFetch<Health>('/api/health'),
    refetchInterval: 15_000,
    retry: 1,
  })
}
