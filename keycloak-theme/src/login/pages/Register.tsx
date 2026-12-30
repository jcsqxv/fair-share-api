import type { ReactNode } from 'react'

import { AppLink } from '../../components/AppLink'
import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import { useEmailForm } from '../emailForm'
import { WaysIn } from '../WaysIn'

type RegisterContext = PageContext<'register.ftl'>

/** Whether the realm asks only for a name and an email, as this form does. */
export function asksOnlyForNameAndEmail(kcContext: RegisterContext): boolean {
  const names = Object.keys(kcContext.profile.attributesByName)
  return (
    names.length === 2 &&
    names.includes('firstName') &&
    names.includes('email') &&
    !kcContext.passwordRequired &&
    !kcContext.termsAcceptanceRequired &&
    !kcContext.recaptchaRequired
  )
}

export function Register({ kcContext }: { kcContext: RegisterContext }) {
  const { messagesPerField, profile, url } = kcContext
  const { firstName, email } = profile.attributesByName
  const nameError = messagesPerField.getFirstError('firstName')
  const emailError = messagesPerField.getFirstError('email')
  const startAtEmail = Boolean(emailError) && !nameError

  const providers = kcContext.social?.providers ?? []
  const { isOpen, cameBack, open, close } = useEmailForm({
    hasChoice: providers.length > 0,
    startsOpen: messagesPerField.existsError('firstName', 'email', 'global'),
  })
  const webApp = kcContext.client.baseUrl
  const signIn = (
    <p className="row">
      Already have an account? <a href={url.loginUrl}>Sign in</a>
    </p>
  )

  if (!isOpen)
    return (
      <Page kcContext={kcContext} title="Create your account">
        <WaysIn providers={providers} cameBack={cameBack} onEmail={open} />
        <Terms webApp={webApp}>Either way,</Terms>
        {signIn}
      </Page>
    )

  return (
    <Page kcContext={kcContext} title="Create your account">
      {messagesPerField.existsError('global') && (
        <Notice tone="problem">
          <Html>{messagesPerField.get('global')}</Html>
        </Notice>
      )}
      <form action={url.registrationAction} method="post">
        <Field
          id="firstName"
          label="Your name"
          help="What people in your groups see"
          type="text"
          autoComplete="name"
          defaultValue={firstName?.value}
          error={nameError}
          autoFocus={!startAtEmail}
        />
        <Field
          id="email"
          label="Email"
          type="email"
          autoComplete="email"
          defaultValue={email?.value}
          error={emailError}
          autoFocus={startAtEmail}
        />
        <p className="help">
          We’ll send you a link to confirm your email. Then you choose a
          password.
        </p>
        <Terms webApp={webApp}>By creating an account,</Terms>
        <button type="submit" className="button is-main">
          Create account
        </button>
      </form>
      {providers.length > 0 ? (
        <p className="row">
          <button type="button" className="link" onClick={close}>
            Other ways to sign up
          </button>
        </p>
      ) : (
        signIn
      )}
    </Page>
  )
}

function Terms({ webApp, children }: { webApp?: string; children: ReactNode }) {
  return (
    <p className="help">
      {children} you agree to the{' '}
      <AppLink webApp={webApp} path="/terms">
        terms
      </AppLink>
      . The{' '}
      <AppLink webApp={webApp} path="/privacy">
        privacy policy
      </AppLink>{' '}
      says what we do with your data.
    </p>
  )
}
