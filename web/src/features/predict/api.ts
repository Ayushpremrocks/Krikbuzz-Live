import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'
import { authHeader, useSession } from '../auth/session'

export const BUCKETS = ['0-5', '6-10', '11+'] as const
export type BucketId = (typeof BUCKETS)[number]

export interface Prediction {
  id: number
  edition: number
  innings: number
  over: number
  bucket: BucketId
  status: 'pending' | 'scored' | 'void'
  points: number
  actualRuns: number | null
  createdAt: string
}

export interface OpenWindow {
  edition: number
  innings: number
  over: number
  /** Legal balls left in the over being bowled; 0 means the next delivery locks it. */
  ballsUntilLock: number
  /** False during the chase's last over: the next edition opens for calls when this one ends. */
  available: boolean
  myPrediction: Prediction | null
}

export interface LeaderRow {
  rank: number
  userId: number
  name: string
  points: number
  predictions: number
}

export const predictKeys = {
  open: (matchId: string) => ['predictions', matchId, 'open'] as const,
  mine: (matchId: string) => ['predictions', matchId, 'mine'] as const,
  leaderboard: (matchId: string) => ['leaderboard', matchId] as const,
}

export function useOpenWindow(matchId: string) {
  const session = useSession()
  return useQuery({
    queryKey: [...predictKeys.open(matchId), session?.user.id ?? 'anon'],
    queryFn: () => apiFetch<OpenWindow>(`/api/matches/${matchId}/predictions/open`, { headers: authHeader(session) }),
  })
}

export function useMyPredictions(matchId: string) {
  const session = useSession()
  return useQuery({
    queryKey: [...predictKeys.mine(matchId), session?.user.id ?? 'anon'],
    queryFn: () =>
      apiFetch<{ predictions: Prediction[] }>(`/api/matches/${matchId}/predictions`, { headers: authHeader(session) }),
    enabled: session !== null,
  })
}

export function useLeaderboard(matchId: string) {
  return useQuery({
    queryKey: predictKeys.leaderboard(matchId),
    queryFn: () => apiFetch<{ leaderboard: LeaderRow[] }>(`/api/matches/${matchId}/leaderboard`),
  })
}

export function usePredict(matchId: string) {
  const session = useSession()
  const client = useQueryClient()
  return useMutation({
    mutationFn: (body: { innings: number; over: number; bucket: BucketId }) =>
      apiFetch<Prediction>(`/api/matches/${matchId}/predictions`, {
        method: 'POST',
        body: JSON.stringify(body),
        headers: authHeader(session),
      }),
    onSettled: () => {
      void client.invalidateQueries({ queryKey: ['predictions', matchId] })
    },
  })
}
