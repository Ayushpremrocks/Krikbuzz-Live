import { useCallback, useEffect, useRef, useState } from 'react'

/** The slice of the Web Speech API we use (not in TypeScript's DOM lib). */
interface Recognition {
  lang: string
  interimResults: boolean
  continuous: boolean
  maxAlternatives: number
  onresult: ((e: RecognitionResultEvent) => void) | null
  onerror: ((e: { error: string }) => void) | null
  onend: (() => void) | null
  start(): void
  stop(): void
  abort(): void
}

interface RecognitionResultEvent {
  resultIndex: number
  results: ArrayLike<{ isFinal: boolean; 0: { transcript: string } }>
}

type RecognitionCtor = new () => Recognition

function recognitionCtor(): RecognitionCtor | null {
  if (typeof window === 'undefined') return null
  const w = window as unknown as { SpeechRecognition?: RecognitionCtor; webkitSpeechRecognition?: RecognitionCtor }
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null
}

export function speechSupported(): boolean {
  return recognitionCtor() !== null
}

export function speechErrorText(code: string): string {
  switch (code) {
    case 'not-allowed':
    case 'service-not-allowed':
      return 'Microphone access is blocked. Allow it for this site, or type your question.'
    case 'no-speech':
      return "Didn't catch that. Try again, or type your question."
    case 'audio-capture':
      return 'No microphone found. Type your question instead.'
    case 'network':
      return 'Voice needs a connection. Type your question instead.'
    default:
      return 'Voice input stopped. Type your question instead.'
  }
}

/**
 * Voice input for Ask: one utterance per tap. Interim words are shown as they come; the final
 * transcript is handed to `onFinal`. Uses Indian English, which also catches most Hinglish.
 */
export function useSpeech(onFinal: (text: string) => void, lang = 'en-IN') {
  const [listening, setListening] = useState(false)
  const [interim, setInterim] = useState('')
  const [error, setError] = useState<string | null>(null)
  const rec = useRef<Recognition | null>(null)
  const finalRef = useRef(onFinal)
  useEffect(() => {
    finalRef.current = onFinal
  })

  useEffect(() => () => rec.current?.abort(), [])

  const start = useCallback(() => {
    const Ctor = recognitionCtor()
    if (!Ctor || rec.current) return
    const r = new Ctor()
    r.lang = lang
    r.interimResults = true
    r.continuous = false
    r.maxAlternatives = 1
    r.onresult = (e) => {
      let heard = ''
      let done = false
      for (let i = 0; i < e.results.length; i++) {
        const result = e.results[i]
        if (!result) continue
        heard += result[0].transcript
        if (result.isFinal) done = true
      }
      if (done) {
        setInterim('')
        finalRef.current(heard.trim())
      } else {
        setInterim(heard)
      }
    }
    r.onerror = (e) => {
      if (e.error !== 'aborted') setError(speechErrorText(e.error))
    }
    r.onend = () => {
      rec.current = null
      setListening(false)
      setInterim('')
    }
    rec.current = r
    setError(null)
    setInterim('')
    setListening(true)
    try {
      r.start()
    } catch {
      rec.current = null
      setListening(false)
      setError(speechErrorText('start'))
    }
  }, [lang])

  const stop = useCallback(() => rec.current?.stop(), [])

  return { supported: speechSupported(), listening, interim, error, start, stop }
}
