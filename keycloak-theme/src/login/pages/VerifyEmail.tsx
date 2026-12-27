import { useCallback, useEffect } from 'react'

import { goTo } from '../../components/goTo'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import { useWaitForLink } from '../signUpTabs'

type VerifyEmailProps = { kcContext: PageContext<'login-verify-email.ftl'> }

export function VerifyEmail({ kcContext }: VerifyEmailProps) {
  const { message, url, user } = kcContext

  useEffect(() => {
    // Loading this page again then shows the step Keycloak is on, too.
    window.history.replaceState(window.history.state, '', currentStep())
  }, [])
  useWaitForLink(useCallback(() => goTo(currentStep()), []))

  return (
    <Page
      kcContext={kcContext}
      title="Check your email"
      lead={
        <>
          We sent a link to <b>{user?.email ?? 'your address'}</b>. Open it to
          confirm your email, then carry on here.
        </>
      }
    >
      {message?.type === 'error' && (
        <Notice tone="problem">
          <Html>{message.summary}</Html>
        </Notice>
      )}
      <a className="button is-main" href={currentStep()}>
        I’ve opened the link
      </a>
      <p className="row">
        Nothing there? Look in spam, or{' '}
        <a href={url.loginAction}>send it again</a>
      </p>
      <p className="row">
        Wrong address? <a href={url.loginRestartFlowUrl}>Start again</a>
      </p>
    </Page>
  )
}

/**
 * This page's address without the step it was shown for. Keycloak then shows
 * the step it is on now, which has changed if the link was opened in another tab.
 */
function currentStep(): string {
  const address = new URL(window.location.href)
  address.searchParams.delete('execution')
  return address.href
}
