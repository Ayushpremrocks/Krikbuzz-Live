/* Wicket alerts. Imported by the generated service worker (vite.config.ts, workbox.importScripts).
 * The server encrypts each alert for this browser (RFC 8291); the browser decrypts it before this runs. */
self.addEventListener('push', (event) => {
  let alert = { title: 'Wicket!', body: 'Open Krikbuzz Live for the latest score.', tag: 'wicket' }
  try {
    if (event.data) alert = { ...alert, ...event.data.json() }
  } catch {
    // Not JSON: keep the generic alert. A push must always show a notification.
  }
  event.waitUntil(
    self.registration.showNotification(String(alert.title).slice(0, 80), {
      body: String(alert.body).slice(0, 160),
      tag: String(alert.tag),
      renotify: true,
      icon: '/pwa-192.png',
      badge: '/pwa-192.png',
      data: { url: '/' },
    }),
  )
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((windows) => {
      const open = windows.find((w) => new URL(w.url).origin === self.location.origin)
      return open ? open.focus() : self.clients.openWindow('/')
    }),
  )
})
