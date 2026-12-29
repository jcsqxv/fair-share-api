import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'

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
        <Terms webApp={kcContext.client.baseUrl} />
        <button type="submit" className="button is-main">
          Create account
        </button>
      </form>
      <p className="row">
        Already have an account? <a href={url.loginUrl}>Sign in</a>
      </p>
    </Page>
  )
}

/** In a new tab, so that nothing typed here is lost. */
function Terms({ webApp }: { webApp?: string }) {
  const link = (path: string, text: string) =>
    webApp ? (
      <a href={new URL(path, webApp).href} target="_blank" rel="noreferrer">
        {text}
      </a>
    ) : (
      text
    )
  return (
    <p className="help">
      By creating an account, you agree to the {link('/terms', 'terms')}. The{' '}
      {link('/privacy', 'privacy policy')} says what we do with your data.
    </p>
  )
}
