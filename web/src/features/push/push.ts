import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from '../../lib/api'
import { authHeader, type Session } from '../auth/session'

export interface PushKey {
  enabled: boolean
  publicKey?: string
}

export const pushKeys = {
  key: ['push', 'key'] as const,
  status: (userId: number | null) => ['push', 'status', userId] as const,
}

/** Web Push needs a service worker, the Push API and notifications (iOS: only once installed to the home screen). */
export function pushSupported(): boolean {
  return typeof window !== 'undefined' && 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window
}

export function permission(): NotificationPermission {
  return pushSupported() ? Notification.permission : 'denied'
}

function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const b64 = value.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(value.length / 4) * 4, '=')
  const raw = atob(b64)
  const out = new Uint8Array(new ArrayBuffer(raw.length))
  for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i)
  return out
}

/** The service worker registration, or an error if none takes control within a few seconds. */
async function registration(): Promise<ServiceWorkerRegistration> {
  const timeout = new Promise<never>((_, reject) =>
    setTimeout(() => reject(new Error('The app is still installing. Try again in a moment.')), 5000),
  )
  return Promise.race([navigator.serviceWorker.ready, timeout])
}

async function currentSubscription(): Promise<PushSubscription | null> {
  return (await registration()).pushManager.getSubscription()
}

export function usePushKey() {
  return useQuery({
    queryKey: pushKeys.key,
    queryFn: () => apiFetch<PushKey>('/api/push/key'),
    enabled: pushSupported(),
    staleTime: Infinity,
  })
}

/** Whether this browser is subscribed for the signed-in fan (the server is asked, not just the browser). */
export function usePushStatus(session: Session | null) {
  return useQuery({
    queryKey: pushKeys.status(session?.user.id ?? null),
    enabled: pushSupported() && session !== null,
    queryFn: async () => {
      const sub = await currentSubscription()
      if (!sub || !session) return false
      const res = await apiFetch<{ subscribed: boolean }>(
        `/api/push/subscriptions?endpoint=${encodeURIComponent(sub.endpoint)}`,
        { headers: authHeader(session) },
      )
      return res.subscribed
    },
  })
}

export function useTogglePush(session: Session | null, publicKey: string | undefined) {
  const client = useQueryClient()
  return useMutation({
    mutationFn: async (on: boolean) => {
      if (!session) throw new Error('Sign in first.')
      if (on) {
        if (!publicKey) throw new Error('Wicket alerts are not available right now.')
        const granted = await Notification.requestPermission()
        if (granted !== 'granted') throw new Error('Notifications are blocked. Allow them for this site in your browser settings.')
        const reg = await registration()
        let sub = await reg.pushManager.getSubscription()
        try {
          sub ??= await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: base64UrlToBytes(publicKey) })
        } catch {
          // The browser could not reach its push service (private windows and some browsers refuse).
          throw new Error('This browser could not register for alerts. Try Chrome, Edge or Firefox, outside a private window.')
        }
        await apiFetch('/api/push/subscriptions', {
          method: 'POST',
          headers: authHeader(session),
          body: JSON.stringify(sub.toJSON()),
        })
        return true
      }
      const sub = await currentSubscription()
      if (sub) {
        await apiFetch('/api/push/subscriptions', {
          method: 'DELETE',
          headers: authHeader(session),
          body: JSON.stringify({ endpoint: sub.endpoint }),
        })
        await sub.unsubscribe()
      }
      return false
    },
    onSuccess: (on) => client.setQueryData(pushKeys.status(session?.user.id ?? null), on),
  })
}
