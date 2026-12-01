import type { MouseEvent } from 'react'

export const openChatUrl = (url: string) => {
  window.dispatchEvent(new Event('reader-opening-link'))
  window.ReaderChat.openWebLink(url)
}

export const openInBrowser = (event: MouseEvent<HTMLAnchorElement>) => {
  const url = event.currentTarget.getAttribute('href')
  if (url && /^https?:\/\//i.test(url) && window.ReaderChat) {
    event.preventDefault()
    openChatUrl(url)
  }
}
