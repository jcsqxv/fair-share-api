import { useEffect, type ReactNode } from 'react'
import { useInitialize } from 'keycloakify/login/Template.useInitialize'

import type { KcContext } from '../login/KcContext'
import { Blocks } from './Blocks'
import { Mark } from './Mark'

type PageProps = {
  kcContext: KcContext
  title: ReactNode
  /** The browser tab's title, when `title` isn't plain text. */
  tabTitle?: string
  lead?: ReactNode
  children?: ReactNode
}

/** The frame every page shares: the logo on top, and the form beside blocks. */
export function Page({
  kcContext,
  title,
  tabTitle = typeof title === 'string' ? title : undefined,
  lead,
  children,
}: PageProps) {
  // Loads Keycloak's own scripts, such as the one that notices a sign-in that
  // was finished in another tab.
  const { isReadyToRender } = useInitialize({
    kcContext,
    doUseDefaultCss: false,
  })

  useEffect(() => {
    document.title = [tabTitle, 'FairShare'].filter(Boolean).join(' · ')
  }, [tabTitle])

  if (!isReadyToRender) return null

  return (
    <div className="page">
      <header className="bar">
        <span className="logo">
          <Mark />
          FairShare
        </span>
      </header>
      <div className="halves">
        <main className="page-form">
          <h1 className="title">{title}</h1>
          {lead && <p className="lead">{lead}</p>}
          <div className="content">{children}</div>
        </main>
        <Blocks />
      </div>
    </div>
  )
}
