import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { Dialog } from '../Dialog'

function Form({ onClose }: { onClose: () => void }) {
  const [text, setText] = useState('')
  return (
    <>
      <button type="button">Behind</button>
      {/* A new onClose on every render, as the pages pass it. */}
      <Dialog open title="Edit" onClose={() => onClose()}>
        <input aria-label="First" />
        <input aria-label="Second" value={text} onChange={(e) => setText(e.target.value)} />
        <button type="button">Save</button>
      </Dialog>
    </>
  )
}

describe('Dialog', () => {
  it('keeps the cursor where the user types', async () => {
    render(<Form onClose={() => {}} />)
    await userEvent.type(screen.getByLabelText('Second'), 'hello')
    expect(screen.getByLabelText('Second')).toHaveValue('hello')
    expect(screen.getByLabelText('Second')).toHaveFocus()
  })

  it('keeps Tab inside and closes on Escape', async () => {
    const onClose = vi.fn()
    render(<Form onClose={onClose} />)
    const dialog = screen.getByRole('dialog')
    for (let i = 0; i < 8; i++) {
      await userEvent.tab()
      expect(dialog).toContainElement(document.activeElement as HTMLElement)
    }
    for (let i = 0; i < 8; i++) {
      await userEvent.tab({ shift: true })
      expect(dialog).toContainElement(document.activeElement as HTMLElement)
    }
    await userEvent.keyboard('{Escape}')
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})
