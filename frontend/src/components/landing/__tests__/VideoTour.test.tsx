import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { TOUR_VIDEO, chapters } from '../tour'
import { VideoTour } from '../VideoTour'

describe('VideoTour', () => {
  it('loads nothing until played and lists every chapter', () => {
    render(<VideoTour />)
    const video = screen.getByLabelText(/product tour/i) as HTMLVideoElement
    expect(video.getAttribute('src')).toBe(TOUR_VIDEO)
    expect(video.getAttribute('preload')).toBe('none')
    expect(screen.getByRole('navigation', { name: 'Tour chapters' }).querySelectorAll('button')).toHaveLength(chapters.length)
    expect(screen.getByRole('button', { name: 'Play the tour' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Meet Prahari AI/ })).toHaveAttribute('aria-current', 'true')
  })

  it('jumps to a chapter and plays from there', () => {
    const play = vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
    render(<VideoTour />)
    fireEvent.click(screen.getByRole('button', { name: /See everything, live/ }))
    const video = screen.getByLabelText(/product tour/i) as HTMLVideoElement
    expect(video.currentTime).toBe(250)
    expect(play).toHaveBeenCalled()
    fireEvent.play(video)
    expect(screen.queryByRole('button', { name: 'Play the tour' })).toBeNull()
    fireEvent.timeUpdate(video)
    expect(screen.getByRole('button', { name: /See everything, live/ })).toHaveAttribute('aria-current', 'true')
  })
})
