import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { ReplyText } from '../ReplyText.tsx'

describe('ReplyText', () => {
  it('renders bold and code without showing the markers', () => {
    const { container } = render(<ReplyText text="Open **Profile → Bank accounts** and tap `Reset`." />)
    expect(screen.getByText('Profile → Bank accounts').tagName).toBe('STRONG')
    expect(screen.getByText('Reset').tagName).toBe('CODE')
    expect(container.textContent).not.toContain('**')
  })

  it('turns bullet and numbered lines into lists', () => {
    const { container } = render(<ReplyText text={'Steps:\n1. Open the app\n2. Tap Reset\n\n- Keep your card ready\n- Never share the OTP'} />)
    expect(container.querySelectorAll('ol li')).toHaveLength(2)
    expect(container.querySelectorAll('ul li')).toHaveLength(2)
    expect(screen.getByText('Steps:')).toBeInTheDocument()
  })

  it('never renders HTML from the reply', () => {
    const { container } = render(<ReplyText text={'<img src=x onerror=alert(1)> **<b>hi</b>**'} />)
    expect(container.querySelector('img')).toBeNull()
    expect(container.querySelector('b')).toBeNull()
    expect(container.textContent).toContain('<img src=x onerror=alert(1)>')
  })

  it('leaves lone asterisks and plain text alone', () => {
    const { container } = render(<ReplyText text="Fees are 2 * 3 = 6, see *note*." />)
    expect(container.textContent).toBe('Fees are 2 * 3 = 6, see *note*.')
  })
})
