import { act, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { CountUp, Reveal, SplitWords } from '../Reveal'

afterEach(() => vi.unstubAllGlobals())

describe('Reveal', () => {
  it('shows content at once when the browser has no IntersectionObserver', () => {
    render(
      <Reveal data-testid="group">
        <p className="reveal">Inside</p>
      </Reveal>,
    )
    expect(screen.getByTestId('group')).toHaveAttribute('data-shown')
  })

  it('marks the group shown when it scrolls into view, and re-arms it once it is off screen', () => {
    // Two shared observers, enter then leave; every change is delivered to both.
    const callbacks: ((entries: Partial<IntersectionObserverEntry>[]) => void)[] = []
    const fire = (entries: Partial<IntersectionObserverEntry>[]) => callbacks.forEach((cb) => cb(entries))
    vi.stubGlobal(
      'IntersectionObserver',
      class {
        constructor(cb: (entries: Partial<IntersectionObserverEntry>[]) => void) {
          callbacks.push(cb)
        }
        observe() {}
        unobserve() {}
        disconnect() {}
      },
    )
    render(<Reveal data-testid="group">Inside</Reveal>)
    const group = screen.getByTestId('group')
    expect(group).not.toHaveAttribute('data-shown')

    act(() => fire([{ target: group, isIntersecting: false, boundingClientRect: { top: 900 } as DOMRect }]))
    expect(group).not.toHaveAttribute('data-shown')

    act(() => fire([{ target: group, isIntersecting: true, boundingClientRect: { top: 500 } as DOMRect }]))
    expect(group).toHaveAttribute('data-shown')

    // Scrolled past the top: hidden again, and due to come back in from above.
    act(() => fire([{ target: group, isIntersecting: false, boundingClientRect: { top: -400 } as DOMRect }]))
    expect(group).not.toHaveAttribute('data-shown')
    expect(group).toHaveAttribute('data-from', 'above')

    act(() => fire([{ target: group, isIntersecting: true, boundingClientRect: { top: -100 } as DOMRect }]))
    expect(group).toHaveAttribute('data-shown')
  })
})

describe('SplitWords', () => {
  it('keeps the headline readable as plain text', () => {
    render(
      <h2>
        <SplitWords text="Change the base URL." />
      </h2>,
    )
    expect(screen.getByRole('heading')).toHaveTextContent('Change the base URL.')
  })
})

describe('CountUp', () => {
  it('shows the final value when it cannot animate', () => {
    render(<CountUp value="100%" />)
    expect(screen.getAllByText('100%')).toHaveLength(2)
  })
})
