import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'
import { authHeader, useSession } from '../auth/session'

export interface ChatMessage {
  id: number
  user: { id: number; name: string }
  text: string
  createdAt: string
}

export const MAX_CHAT = 280
const KEEP = 100

export const chatKey = (matchId: string) => ['chat', matchId] as const

/** Characters as the server counts them (code points), so an emoji is one. */
export function chatLength(text: string): number {
  return [...text.trim()].length
}

export function useChatHistory(matchId: string) {
  return useQuery({
    queryKey: chatKey(matchId),
    queryFn: () => apiFetch<{ messages: ChatMessage[] }>(`/api/matches/${matchId}/chat?limit=50`),
  })
}

/** Adds a message (from the socket or our own POST) once, in id order, keeping the latest 100. */
export function addChatMessage(client: QueryClient, matchId: string, msg: ChatMessage) {
  client.setQueryData<{ messages: ChatMessage[] }>(chatKey(matchId), (old) => {
    const list = old?.messages ?? []
    if (list.some((m) => m.id === msg.id)) return old
    const next = [...list, msg].sort((a, b) => a.id - b.id)
    return { messages: next.slice(-KEEP) }
  })
}

export function useSendChat(matchId: string) {
  const session = useSession()
  const client = useQueryClient()
  return useMutation({
    mutationFn: (text: string) =>
      apiFetch<ChatMessage>(`/api/matches/${matchId}/chat`, {
        method: 'POST',
        body: JSON.stringify({ text }),
        headers: authHeader(session),
      }),
    onSuccess: (msg) => addChatMessage(client, matchId, msg),
  })
}
