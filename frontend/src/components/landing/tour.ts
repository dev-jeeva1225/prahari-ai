/** Served from `public/media`; bump the version in the file name when the video changes (it is cached for a year). */
export const TOUR_VIDEO = '/media/prahari-tour-v1.mp4'
export const TOUR_POSTER = '/media/prahari-tour-v1-cover.jpg'

/** Chapter start times in seconds, matching the narration of the recorded tour. */
export const chapters = [
  { at: 0, title: 'Why ₹500 is not ₹5000' },
  { at: 26, title: 'The three problems' },
  { at: 59, title: 'One-line integration' },
  { at: 90, title: 'The safe semantic cache' },
  { at: 151, title: 'Personal data never leaves' },
  { at: 183, title: 'Surviving a provider outage' },
  { at: 208, title: 'A real chatbot using Prahari' },
  { at: 243, title: 'The dashboard' },
  { at: 288, title: 'Ask Prahari, the docs assistant' },
  { at: 306, title: 'Wrap-up' },
]

/** A silent 11-second highlight loop for the hover preview (90 KB). */
export const TOUR_PREVIEW = '/media/prahari-tour-v1-preview.mp4'
export const TOUR_LENGTH = '5:35'
