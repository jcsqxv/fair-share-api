import { useEffect } from 'react'

import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import { currentStep } from '../signUpEnd'

type JoinByEmailProps = { kcContext: PageContext<'login-idp-link-email.ftl'> }

/** The other way to show that an account is theirs, for someone from Google. */
export function JoinByEmail({ kcContext }: JoinByEmailProps) {
  const { brokerContext, hasPassword, joinsAccount, url } = kcContext

  useEffect(() => {
    // Loading this page again then shows the step Keycloak is on, and sends no
    // second email.
    window.history.replaceState(window.history.state, '', currentStep())
  }, [])

  return (
    <Page
      kcContext={kcContext}
      title="Check your email"
      lead={
        <>
          We sent a link to <b>{joinsAccount ?? brokerContext.username}</b>.
          Open it to use Google with your account.
        </>
      }
    >
      <a className="button is-main" href={currentStep()}>
        I’ve opened the link
      </a>
      <form action={url.loginAction} method="post">
        <p className="row">
          Nothing there? Look in spam, or{' '}
          <button type="submit" className="link" name="again" value="true">
            send it again
          </button>
        </p>
      </form>
      {hasPassword ? (
        <form action={url.loginAction} method="post">
          <p className="row">
            <button
              type="submit"
              className="link"
              name="byPassword"
              value="true"
            >
              Use your password instead
            </button>
          </p>
        </form>
      ) : (
        <p className="row">
          <a href={url.loginRestartFlowUrl}>Cancel</a>
        </p>
      )}
    </Page>
  )
}
