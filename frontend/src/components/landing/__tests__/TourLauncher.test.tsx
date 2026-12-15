import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { TOUR_PREVIEW } from '../tour'
import { TourLauncher } from '../TourLauncher'

const motion = (reduce: boolean) =>
  vi.stubGlobal('matchMedia', (q: string) => ({ matches: reduce && q.includes('reduce'), media: q, addEventListener() {}, removeEventListener() {} }))

beforeEach(() => {
  motion(false)
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
})
afterEach(() => vi.unstubAllGlobals())

const launcher = () => screen.getByRole('button', { name: /Three ways to break an AI app/ })
const preview = () => document.querySelector(`video[src="${TOUR_PREVIEW}"]`)

describe('TourLauncher', () => {
  it('previews a silent loop on hover, and not with reduced motion', () => {
    render(<TourLauncher />)
    expect(preview()).toBeNull()
    fireEvent.mouseEnter(launcher())
    expect(preview()).not.toBeNull()
    fireEvent.mouseLeave(launcher())
    expect(preview()).toBeNull()

    motion(true)
    fireEvent.mouseEnter(launcher())
    expect(preview()).toBeNull()
  })

  it('opens the tour in a theater view that plays at once, and closes on Escape', () => {
    render(<TourLauncher />)
    launcher().focus()
    fireEvent.click(launcher())
    const dialog = screen.getByRole('dialog', { name: 'Prahari AI product tour' })
    expect(dialog.querySelector('video')?.autoplay).toBe(true)
    expect(screen.getByRole('button', { name: 'Close the tour' })).toHaveFocus()
    expect(document.body.style.overflow).toBe('hidden')

    fireEvent.keyDown(document, { key: 'Escape' })
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.body.style.overflow).toBe('')
    expect(launcher()).toHaveFocus()
  })
})
