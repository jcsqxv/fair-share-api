import type { ReactNode } from 'react'

type AppLinkProps = { webApp?: string; path: string; children: ReactNode }

/** A page of the web app, in a new tab, so that nothing typed here is lost. */
export function AppLink({ webApp, path, children }: AppLinkProps) {
  if (!webApp) return children
  return (
    <a href={new URL(path, webApp).href} target="_blank" rel="noreferrer">
      {children}
    </a>
  )
}
