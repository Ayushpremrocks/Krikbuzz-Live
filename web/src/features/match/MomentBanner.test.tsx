import { act, render } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { MOMENT_MS, MomentBanner } from './MomentBanner'

describe('MomentBanner', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => vi.useRealTimers())

  it('flashes a decorative banner for one ball, then clears', () => {
    const { container, rerender } = render(<MomentBanner moment={null} />)
    expect(container).toBeEmptyDOMElement()

    rerender(<MomentBanner moment={{ kind: 'six', seq: 9 }} />)
    const banner = container.querySelector('[data-moment="six"]')
    expect(banner).toHaveTextContent('Six!')
    expect(banner).toHaveAttribute('aria-hidden', 'true')

    act(() => vi.advanceTimersByTime(MOMENT_MS))
    expect(container).toBeEmptyDOMElement()
  })

  it('a newer moment replaces the old one and gets its full time', () => {
    const { container, rerender } = render(<MomentBanner moment={{ kind: 'four', seq: 1 }} />)
    act(() => vi.advanceTimersByTime(MOMENT_MS - 100))
    rerender(<MomentBanner moment={{ kind: 'wicket', seq: 2 }} />)
    act(() => vi.advanceTimersByTime(200))
    expect(container.querySelector('[data-moment="wicket"]')).toHaveTextContent('Wicket!')
  })
})
