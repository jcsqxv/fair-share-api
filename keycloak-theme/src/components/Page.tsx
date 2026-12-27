import { useEffect, type ReactNode } from 'react'
import { useInitialize } from 'keycloakify/login/Template.useInitialize'

import type { KcContext } from '../login/KcContext'
import { Mark, type MarkState } from './Mark'

type PageProps = {
  kcContext: KcContext
  title: ReactNode
  /** The browser tab's title, when `title` isn't plain text. */
  tabTitle?: string
  lead?: ReactNode
  mark?: MarkState
  children?: ReactNode
}

/** The frame every page shares: logo, title and content beside a large mark. */
export function Page({
  kcContext,
  title,
  tabTitle = typeof title === 'string' ? title : undefined,
  lead,
  mark = 'whole',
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
      <main className="page-form">
        <div className="logo">
          <Mark />
          FairShare
        </div>
        <h1 className="title">{title}</h1>
        {lead && <p className="lead">{lead}</p>}
        <div className="content">{children}</div>
      </main>
      <div className={mark === 'whole' ? 'page-art' : `page-art is-${mark}`}>
        <Mark state={mark} />
      </div>
    </div>
  )
}
