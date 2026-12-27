import { useMutation } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'

export interface AskAnswer {
  answer: string
  /** The typed tool that produced it, e.g. "top_scorer" or "cannot_answer". */
  tool: string
  /** "gemini" or "groq" when a model picked the tool, "keywords" for the keyword router. */
  source: string
}

export const MAX_QUESTION = 300

export function questionLength(text: string): number {
  return [...text.trim()].length
}

export function useAsk(matchId: string) {
  return useMutation({
    mutationFn: (question: string) =>
      apiFetch<AskAnswer>(`/api/matches/${matchId}/ask`, { method: 'POST', body: JSON.stringify({ question }) }),
  })
}
