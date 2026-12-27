import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import guide from '@/content/user-guide.md?raw'
import { slug, splitGuide } from '@/lib/guide'
import { repoDocUrl } from '@/lib/links'
import { GuidePage } from '@/pages/GuidePage'

/** Paths of the files the site serves from `public/`. */
const served = Object.keys(import.meta.glob('/public/**/*.{webp,pdf}')).map((f) => f.replace('/public', ''))

function show(path = '/guide') {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <GuidePage />
    </MemoryRouter>,
  )
}

describe('user guide', () => {
  it('has a unique anchor for every heading and no broken link inside the guide', () => {
    const { container } = show()
    const ids = [...container.querySelectorAll('[id]')].map((e) => e.id)
    expect(new Set(ids).size).toBe(ids.length)
    const targets = [...container.querySelectorAll('a[href^="#"]')].map((a) => a.getAttribute('href')!.slice(1))
    expect(targets.length).toBeGreaterThan(20)
    expect(targets.filter((t) => !ids.includes(t))).toEqual([])
  })

  it('has every screenshot and the PDF it links to', () => {
    const { container } = show()
    const images = [...container.querySelectorAll('img')]
    expect(images.length).toBeGreaterThan(10)
    const files = [...images.map((i) => i.getAttribute('src')!), screen.getByRole('link', { name: /Download PDF/ }).getAttribute('href')!]
    expect(files.filter((f) => !served.includes(f))).toEqual([])
    expect(images.every((i) => i.alt.length > 10)).toBe(true)
  })

  it('makes site links absolute for the PDF only', () => {
    const first = show()
    expect(screen.getByRole('link', { name: 'live demo' })).toHaveAttribute('href', '/demo')
    first.unmount()
    show('/guide?pdf')
    expect(screen.getByRole('link', { name: 'live demo' })).toHaveAttribute('href', 'https://prahari-ai-sigma.vercel.app/demo')
  })

  it('does not take a comment in a code block for a chapter', () => {
    expect(splitGuide('# T\nintro\n## One\n```\n## not a chapter\n```\n').chapters.map((c) => c.title)).toEqual(['One'])
    expect(splitGuide(guide).chapters.length).toBeGreaterThan(15)
  })

  it('gets links from Juno to the guide page, not to GitHub', () => {
    expect(slug('Why "Guard refused" is good news')).toBe('why-guard-refused-is-good-news')
    expect(repoDocUrl('frontend/src/content/user-guide.md', 'sign-in')).toBe('/guide#sign-in')
  })
})
