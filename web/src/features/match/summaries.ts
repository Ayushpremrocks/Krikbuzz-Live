import { useQuery, type QueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'
import type { InningsSummary } from './useMatchFeed'

export const summaryKey = (matchId: string) => ['summaries', matchId] as const

/** Newest first: the current edition's innings summaries, then the previous edition's. */
export function useSummaries(matchId: string) {
  return useQuery({
    queryKey: summaryKey(matchId),
    queryFn: () => apiFetch<{ summaries: InningsSummary[] }>(`/api/matches/${encodeURIComponent(matchId)}/summaries`),
    staleTime: 60_000,
  })
}

/** A summary from the socket, once, newest first. */
export function addSummary(client: QueryClient, matchId: string, s: InningsSummary) {
  client.setQueryData<{ summaries: InningsSummary[] }>(summaryKey(matchId), (old) => {
    const list = old?.summaries ?? []
    if (list.some((x) => x.edition === s.edition && x.innings === s.innings)) return old
    const next = [s, ...list].sort((a, b) => b.edition - a.edition || b.innings - a.innings)
    return { summaries: next.slice(0, 4) }
  })
}
