import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'

type VerifyEmailProps = { kcContext: PageContext<'login-verify-email.ftl'> }

export function VerifyEmail({ kcContext }: VerifyEmailProps) {
  const { message, url, user } = kcContext

  return (
    <Page
      kcContext={kcContext}
      title="Check your email"
      mark="apart"
      lead={
        <>
          We sent a link to <b>{user?.email ?? 'your address'}</b>. Open it to
          choose a password.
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
