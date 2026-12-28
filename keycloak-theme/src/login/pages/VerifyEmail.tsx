import { useCallback, useEffect, type MouseEvent } from 'react'

import { goTo } from '../../components/goTo'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'
import { forgottenPassword } from '../forgottenPassword'
import { currentStep, useSignUpEnd, type SignUpEnd } from '../signUpEnd'
import { useWaitForLink } from '../signUpTabs'

type VerifyEmailProps = {
  kcContext: PageContext<'login-verify-email.ftl'>
  i18n: I18n
}

/**
 * True for someone who has a password already as well, and for someone who used
 * another person's address: they learn nothing about the account.
 */
const over: Record<SignUpEnd, { title: string; lead: string }> = {
  'opened elsewhere': {
    title: 'Carry on where you opened the link',
    lead: 'If you haven’t chosen a password yet, choose it there. Then you can sign in here too.',
  },
  'ran out': {
    title: 'This page has run out',
    lead: 'It was open for too long. Open the link in your email and carry on there. Once you have a password, you can sign in here too.',
  },
}

export function VerifyEmail({ kcContext, i18n: { msgStr } }: VerifyEmailProps) {
  const { client, message, url, user } = kcContext
  const { end, look } = useSignUpEnd(user?.email)

  useEffect(() => {
    // Loading this page again then shows the step Keycloak is on, too.
    window.history.replaceState(window.history.state, '', currentStep())
  }, [])
  useWaitForLink(useCallback(() => goTo(currentStep()), []))

  async function goOn(event: MouseEvent) {
    // Such as opening it in a new tab.
    if (event.metaKey || event.ctrlKey || event.shiftKey) return
    event.preventDefault()
    if (!(await look())) goTo(currentStep())
  }

  if (end)
    return (
      <Page
        kcContext={kcContext}
        title={over[end].title}
        lead={<span role="status">{over[end].lead}</span>}
      >
        <a className="button is-main" href={client.baseUrl ?? url.loginUrl}>
          Sign in
        </a>
        <p className="row">
          Didn’t get to choose one?{' '}
          <a href={forgottenPassword(url.loginResetCredentialsUrl)}>
            Choose a password
          </a>
        </p>
      </Page>
    )

  return (
    <Page
      kcContext={kcContext}
      title="Check your email"
      lead={
        // Read out when it changes.
        <span role="status">
          We sent a link to <b>{user?.email ?? 'your address'}</b>. Open it to
          confirm your email, then carry on here.
        </span>
      }
    >
      {message?.type === 'error' && (
        <Notice tone="problem">
          <Html>
            {inMinutes(message.summary, msgStr('emailVerifySendCooldown'))}
          </Html>
        </Notice>
      )}
      <a className="button is-main" href={currentStep()} onClick={goOn}>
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
 * Keycloak counts the wait before another email in seconds. More than a minute
 * reads better in minutes, rounded up so that asking then works.
 */
function inMinutes(summary: string, wait: string): string {
  const [before = '', after] = wait.split('{0}')
  if (after === undefined || !summary.startsWith(before)) return summary
  const seconds = Number(summary.slice(before.length, -after.length))
  if (!(seconds > 60)) return summary
  const counted = `${before}${seconds} seconds`
  return summary.replace(counted, `${before}${Math.ceil(seconds / 60)} minutes`)
}
