import { useQuery } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'
import type { MatchSummary } from './types'

export const matchKey = (matchId: string) => ['match', matchId] as const

/** Match summary (teams, current innings, result). Refreshed on caught_up and on every match_event. */
export function useMatch(matchId = 'demo') {
  return useQuery({
    queryKey: matchKey(matchId),
    queryFn: () => apiFetch<MatchSummary>(`/api/matches/${encodeURIComponent(matchId)}`),
    staleTime: 30_000,
  })
}
