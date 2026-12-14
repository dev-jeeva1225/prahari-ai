export const REPO_URL = 'https://github.com/dev-jeeva1225/prahari-ai'

/** A Markdown file in the repository, opened at a heading. */
export function repoDocUrl(path: string, anchor?: string): string {
  return `${REPO_URL}/blob/main/${path}${anchor ? `#${anchor}` : ''}`
}
