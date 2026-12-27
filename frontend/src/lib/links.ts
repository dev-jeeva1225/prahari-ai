export const REPO_URL = 'https://github.com/dev-jeeva1225/prahari-ai'
/** The public site, for links that leave it, such as those in the PDF guide. */
export const SITE_URL = 'https://prahari-ai-sigma.vercel.app'
/** The example customer chatbot that calls Prahari. */
export const PAYSETU_URL = 'https://paysetu-support.vercel.app'

/** A documentation file opened at a heading: the user guide on this site, any other file on GitHub. */
export function repoDocUrl(path: string, anchor?: string): string {
  if (path === 'frontend/src/content/user-guide.md') return `/guide${anchor ? `#${anchor}` : ''}`
  return `${REPO_URL}/blob/main/${path}${anchor ? `#${anchor}` : ''}`
}
