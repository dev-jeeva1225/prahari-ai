/** GitHub's heading anchor, so a link to a guide section works on the site and on GitHub. */
export function slug(text: string): string {
  return text
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\p{M}\s_-]/gu, '')
    .trim()
    .replace(/\s/g, '-')
}

export type Chapter = { id: string; title: string; body: string }

/** Splits the guide into its introduction and one chapter per `##` heading. Code blocks are left alone. */
export function splitGuide(markdown: string): { intro: string; chapters: Chapter[] } {
  const intro: string[] = []
  const chapters: { title: string; lines: string[] }[] = []
  let fenced = false
  for (const line of markdown.split('\n')) {
    if (line.startsWith('```')) fenced = !fenced
    if (!fenced && line.startsWith('## ')) chapters.push({ title: line.slice(3).trim(), lines: [] })
    else if (!fenced && line.startsWith('# ')) continue // The page has its own title.
    else (chapters.at(-1)?.lines ?? intro).push(line)
  }
  return {
    intro: intro.join('\n').trim(),
    chapters: chapters.map((c) => ({ id: slug(c.title), title: c.title, body: c.lines.join('\n').trim() })),
  }
}
