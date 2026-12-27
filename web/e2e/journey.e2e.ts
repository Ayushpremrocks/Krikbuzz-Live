import { expect, test, type Page } from '@playwright/test'

const shots = 'test-results/screens'

async function noHorizontalScroll(page: Page) {
  const width = await page.evaluate(() => document.documentElement.scrollWidth)
  expect(width, 'page is wider than the 360 px screen').toBeLessThanOrEqual(360)
}

test('a fan follows the match, reads the card, asks, signs up and chats at 360 px', async ({ page }) => {
  await page.goto('/')

  // Live: the scorebug, the realtime pill and balls arriving every ~2.5 s.
  await expect(page.getByRole('tab', { name: 'Live' })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByLabel('System status').getByText(/^Live/)).toBeVisible()
  const deliveries = page.getByRole('list', { name: 'Recent deliveries, newest first' }).getByRole('listitem')
  await expect(deliveries.first()).toBeVisible()
  const firstSeen = await deliveries.first().innerText()
  await expect.poll(async () => deliveries.first().innerText(), { timeout: 8_000 }).not.toBe(firstSeen)
  await expect(page.getByRole('list', { name: 'Deliveries this over' })).toBeVisible()
  await noHorizontalScroll(page)
  await page.screenshot({ path: `${shots}/1-live.png`, fullPage: false })

  // Keyboard only: Tab to the tab list, arrow to the Scorecard.
  await page.getByRole('tab', { name: 'Live' }).focus()
  await page.keyboard.press('ArrowRight')
  await expect(page.getByRole('tab', { name: 'Scorecard' })).toBeFocused()
  await expect(page.getByRole('table', { name: /^Batting, / })).toBeVisible()
  await expect(page.getByRole('table', { name: /^Bowling, / })).toBeVisible()
  await noHorizontalScroll(page)
  await page.screenshot({ path: `${shots}/2-scorecard.png`, fullPage: true })
  // Scrolled down, the tabs stay pinned and a compact score replaces the scorebug.
  // Early in an innings the card can be too short to scroll; a spacer makes the check independent of match state.
  await page.evaluate(() => {
    const spacer = document.createElement('div')
    spacer.id = 'e2e-spacer'
    spacer.style.height = '2000px'
    document.querySelector('[role=tabpanel]:not([hidden])')!.append(spacer)
    window.scrollTo(0, document.body.scrollHeight)
  })
  await expect(page.getByRole('tablist', { name: 'Match centre' })).toBeInViewport()
  await expect(page.getByTestId('score-strip')).toBeVisible()
  await page.screenshot({ path: `${shots}/2b-scrolled.png` })
  await page.evaluate(() => {
    document.getElementById('e2e-spacer')?.remove()
    window.scrollTo(0, 0)
  })

  // Ask: a suggestion, answered from the data, and the answer takes focus.
  await page.getByRole('tab', { name: 'Ask' }).click()
  await page.getByRole('button', { name: "What's the score?" }).click()
  const answer = page.getByRole('list', { name: 'Questions and answers' }).getByRole('listitem').last()
  await expect(answer).toContainText(/\d+\/\d+|Result:|hasn't started|about to start/)
  await expect(answer).toBeFocused()
  await page.getByRole('textbox', { name: 'Question' }).fill('Who will win?')
  await page.keyboard.press('Enter')
  await expect(page.getByText(/I can't predict/)).toBeVisible()
  await noHorizontalScroll(page)
  await page.screenshot({ path: `${shots}/3-ask.png`, fullPage: true })

  // Chat: signed out sees the prompt; sign up from the header, then send.
  await page.getByRole('tab', { name: 'Chat' }).click()
  await expect(page.getByText('Sign in to join the chat.')).toBeVisible()
  await page.getByRole('region', { name: 'Fan chat' }).getByRole('button', { name: 'Sign in', exact: true }).click()
  const form = page.getByRole('form', { name: 'Sign in', exact: true })
  await form.getByRole('button', { name: 'New here? Create an account' }).click()
  const signup = page.getByRole('form', { name: 'Create account' })
  await signup.getByLabel('Name').fill('E2E Fan')
  await signup.getByLabel('Email').fill(`e2e-${Date.now()}@example.com`)
  await signup.getByLabel('Password').fill('password123')
  await signup.getByRole('button', { name: 'Create account' }).click()
  const text = `e2e says hello ${Date.now()}`
  await page.getByRole('textbox', { name: 'Message' }).fill(text)
  await page.keyboard.press('Enter')
  await expect(page.getByRole('list', { name: 'Chat messages, newest last' }).getByText(text)).toBeVisible()
  await expect(page.getByRole('tablist', { name: 'Match centre' })).toBeInViewport()
  await noHorizontalScroll(page)
  await page.screenshot({ path: `${shots}/4-chat.png`, fullPage: false })

  // Predict: the open over is shown with the three buckets.
  await page.getByRole('tab', { name: 'Predict' }).click()
  await expect(page.getByRole('radio', { name: /0-5/ }).or(page.getByText(/predictions are closed|no over/i)).first()).toBeVisible()
  await noHorizontalScroll(page)
  await page.screenshot({ path: `${shots}/5-predict.png`, fullPage: true })
})

test('the scorecard opens offline once the app has been visited (PWA)', async ({ page, context }) => {
  await page.goto('/')
  await page.evaluate(async () => {
    await navigator.serviceWorker.ready
  })
  // A second load runs under the service worker's control, which caches the match reads.
  await page.reload()
  await page.getByRole('tab', { name: 'Scorecard' }).click()
  await expect(page.getByRole('table', { name: /^Batting, / })).toBeVisible()

  await context.setOffline(true)
  await page.reload()
  await expect(page.getByRole('heading', { name: /Krik/ })).toBeVisible()
  await page.getByRole('tab', { name: 'Scorecard' }).click()
  await expect(page.getByRole('table', { name: /^Batting, / })).toBeVisible()
  await expect(page.getByText('Showing the last scorecard received')).toBeVisible()
  await page.screenshot({ path: `${shots}/6-offline-scorecard.png` })
  await context.setOffline(false)
})

test('reduced motion turns the animations off', async ({ browser }) => {
  const context = await browser.newContext({ reducedMotion: 'reduce', viewport: { width: 360, height: 780 } })
  const page = await context.newPage()
  await page.goto('/')
  const duration = await page.evaluate(() => {
    const el = document.createElement('div')
    el.className = 'moment-in'
    document.body.append(el)
    return getComputedStyle(el).animationDuration
  })
  expect(parseFloat(duration)).toBeLessThan(0.001)
  await context.close()
})

test('focus is always visible on keyboard navigation', async ({ page }) => {
  await page.goto('/')
  await page.keyboard.press('Tab')
  const outline = await page.evaluate(() => {
    const el = document.activeElement as HTMLElement
    const s = getComputedStyle(el)
    return { style: s.outlineStyle, width: parseFloat(s.outlineWidth) }
  })
  expect(outline.style).not.toBe('none')
  expect(outline.width).toBeGreaterThanOrEqual(2)
})

test.describe('wicket alerts', () => {
  test('a wicket push from the server becomes a notification', async ({ page, context, baseURL }) => {
    await context.grantPermissions(['notifications'], { origin: baseURL })
    const cdp = await context.newCDPSession(page)
    await cdp.send('ServiceWorker.enable')
    const registered = new Promise<{ registrationId: string; scopeURL: string }>((resolve) =>
      cdp.on('ServiceWorker.workerRegistrationUpdated', (e) => {
        if (e.registrations[0]) resolve(e.registrations[0])
      }),
    )
    await page.goto('/')
    await page.evaluate(() => navigator.serviceWorker.ready)
    const reg = await registered

    // The browser hands the decrypted payload to the service worker; CDP delivers it the same way.
    await cdp.send('ServiceWorker.deliverPushMessage', {
      origin: new URL(reg.scopeURL).origin,
      registrationId: reg.registrationId,
      data: JSON.stringify({ title: 'WICKET! A. Varma 28 (19)', body: 'c G. Rawat b P. Hansda · River Rangers 63/3 (7.5 ov)', tag: 'wicket-1', seq: 1 }),
    })

    await expect
      .poll(() => page.evaluate(async () => (await (await navigator.serviceWorker.ready).getNotifications()).map((n) => [n.title, n.body])))
      .toEqual([['WICKET! A. Varma 28 (19)', 'c G. Rawat b P. Hansda · River Rangers 63/3 (7.5 ov)']])
    await expect(page.getByRole('region', { name: /Wicket alerts/ })).toBeVisible()
  })
})
