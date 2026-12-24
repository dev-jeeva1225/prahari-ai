export const REPO_URL = 'https://github.com/dev-jeeva1225/prahari-ai'
/** The example customer chatbot that calls Prahari. */
export const PAYSETU_URL = 'https://paysetu-support.vercel.app'

/** A Markdown file in the repository, opened at a heading. */
export function repoDocUrl(path: string, anchor?: string): string {
  return `${REPO_URL}/blob/main/${path}${anchor ? `#${anchor}` : ''}`
}
