import { act, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { InspectionSlip } from '../InspectionSlip'

// Only the front slip carries a stamp.
const front = () => ['Refused', 'Masked', 'Rerouted'].filter((s) => screen.queryByText(s))

beforeEach(() => void vi.useFakeTimers())
afterEach(() => void vi.useRealTimers())

describe('InspectionSlip', () => {
  it('moves itself once, then waits for the visitor', () => {
    render(<InspectionSlip />)
    expect(front()).toEqual(['Refused'])
    act(() => void vi.advanceTimersByTime(3000))
    expect(front()).toEqual(['Masked'])
    act(() => void vi.advanceTimersByTime(60_000))
    expect(front()).toEqual(['Masked'])
  })

  it('moves both ways with the arrows, wraps round, and drops the self-move', () => {
    render(<InspectionSlip />)
    fireEvent.click(screen.getByRole('button', { name: 'Previous slip' }))
    expect(front()).toEqual(['Rerouted'])
    expect(screen.getByRole('status')).toHaveTextContent('Slip 3 of 3. Rerouted')
    fireEvent.click(screen.getByRole('button', { name: 'Next slip' }))
    expect(front()).toEqual(['Refused'])
    act(() => void vi.advanceTimersByTime(60_000))
    expect(front()).toEqual(['Refused'])
  })

  it('follows a swipe, and ignores a small slip of the finger', () => {
    const { container } = render(<InspectionSlip />)
    const deck = container.querySelector('button[aria-hidden]')!
    const swipe = (from: number, to: number) => {
      fireEvent.touchStart(deck, { touches: [{ clientX: from }] })
      fireEvent.touchEnd(deck, { changedTouches: [{ clientX: to }] })
    }
    swipe(200, 180)
    expect(front()).toEqual(['Refused'])
    swipe(200, 80)
    expect(front()).toEqual(['Masked'])
    swipe(80, 200)
    expect(front()).toEqual(['Refused'])
  })
})
