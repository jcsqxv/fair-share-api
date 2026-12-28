import { useEffect, useLayoutEffect, type ReactNode } from 'react'
import { useInitialize } from 'keycloakify/login/Template.useInitialize'

import type { KcContext } from '../login/KcContext'
import { Blocks } from './Blocks'
import { checkForms } from './checkForms'
import { Mark } from './Mark'

type FrameProps = {
  title: ReactNode
  /** The browser tab's title, when `title` isn't plain text. */
  tabTitle?: string
  lead?: ReactNode
  children?: ReactNode
}

/** A page of Keycloak's in the frame, with the scripts Keycloak wants on it. */
export function Page({
  kcContext,
  ...frame
}: FrameProps & { kcContext: KcContext }) {
  // Loads Keycloak's own scripts, such as the one that notices a sign-in that
  // was finished in another tab.
  const { isReadyToRender } = useInitialize({
    kcContext,
    doUseDefaultCss: false,
  })

  return isReadyToRender && <Frame {...frame} />
}

/** The frame every page shares: the logo on top, and the form beside blocks. */
export function Frame({
  title,
  tabTitle = typeof title === 'string' ? title : undefined,
  lead,
  children,
}: FrameProps) {
  // The blocks in index.html show until there is a page.
  useLayoutEffect(() => document.getElementById('opening')?.remove(), [])
  useLayoutEffect(checkForms, [])

  useEffect(() => {
    document.title = [tabTitle, 'FairShare'].filter(Boolean).join(' · ')
  }, [tabTitle])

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
