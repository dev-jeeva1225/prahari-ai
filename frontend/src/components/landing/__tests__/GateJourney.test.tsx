import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { GateJourney } from '../GateJourney'

afterEach(() => vi.restoreAllMocks())

const nextFrame = () => act(() => new Promise<void>((done) => requestAnimationFrame(() => done())))

describe('GateJourney', () => {
  it('lists every gate and moves the request forward and back with the scroll', async () => {
    let top = 2000
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ top, height: 400 }) as DOMRect)
    render(<GateJourney />)
    await nextFrame()
    expect(screen.getAllByRole('listitem')).toHaveLength(8)
    expect(screen.getByText('Gate 1 / 8')).toBeInTheDocument()

    top = -2000
    window.dispatchEvent(new Event('scroll'))
    await nextFrame()
    expect(screen.getByText('Gate 8 / 8')).toBeInTheDocument()

    top = 2000
    window.dispatchEvent(new Event('scroll'))
    await nextFrame()
    expect(screen.getByText('Gate 1 / 8')).toBeInTheDocument()
  })

  it('shows a clicked gate and keeps it until the section leaves the screen', async () => {
    let top = 300
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(() => ({ top, height: 400 }) as DOMRect)
    render(<GateJourney />)
    await nextFrame()
    await userEvent.click(screen.getByRole('button', { name: /Cache lookup/ }))
    expect(screen.getByText('Gate 4 / 8')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Cache lookup/ })).toHaveAttribute('aria-current', 'step')

    top = 100
    window.dispatchEvent(new Event('scroll'))
    await nextFrame()
    expect(screen.getByText('Gate 4 / 8')).toBeInTheDocument()

    top = -2000
    window.dispatchEvent(new Event('scroll'))
    await nextFrame()
    expect(screen.getByText('Gate 8 / 8')).toBeInTheDocument()
  })
})
