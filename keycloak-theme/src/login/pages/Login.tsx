import { AppLink } from '../../components/AppLink'
import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import { ProviderButton } from '../../components/ProviderButton'
import type { PageContext } from '../KcContext'
import { useEmailForm } from '../emailForm'
import type { I18n } from '../i18n'
import { WaysIn } from '../WaysIn'

type LoginProps = { kcContext: PageContext<'login.ftl'>; i18n: I18n }

export function Login({ kcContext, i18n }: LoginProps) {
  const { auth, login, messagesPerField, realm, social, url } = kcContext
  const error = messagesPerField.getFirstError('username', 'password')
  const invalid = error ? true : undefined
  const providers = social?.providers ?? []
  const hasOtherWays = realm.password && providers.length > 0
  const { isOpen, cameBack, open, close } = useEmailForm({
    hasChoice: hasOtherWays,
    startsOpen:
      Boolean(error || login.username) ||
      kcContext.message?.summary === i18n.msgStr('emailSentMessage'),
  })
  const createAccount = realm.registrationAllowed &&
    !kcContext.registrationDisabled && (
      <p className="row">
        New here? <a href={url.registrationUrl}>Create an account</a>
      </p>
    )

  if (!isOpen)
    return (
      <Page kcContext={kcContext} title="Sign in">
        <LoginMessage kcContext={kcContext} i18n={i18n} error={error} />
        <WaysIn providers={providers} cameBack={cameBack} onEmail={open} />
        <p className="help">
          Using {names(providers)} for the first time creates your account, and
          you agree to the{' '}
          <AppLink webApp={kcContext.client.baseUrl} path="/terms">
            terms
          </AppLink>
          .
        </p>
        {createAccount}
      </Page>
    )

  return (
    <Page
      kcContext={kcContext}
      title={hasOtherWays ? 'Sign in with email' : 'Sign in'}
    >
      <LoginMessage kcContext={kcContext} i18n={i18n} error={error} />
      {realm.password && (
        <form action={url.loginAction} method="post">
          <Field
            id="username"
            label="Email"
            // Not "email": an account made by hand may have another username.
            type="text"
            inputMode="email"
            autoCapitalize="none"
            autoComplete="username"
            defaultValue={login.username ?? ''}
            aria-invalid={invalid}
            autoFocus={!login.username}
          />
          <Field
            id="password"
            label="Password"
            type="password"
            autoComplete="current-password"
            aria-invalid={invalid}
            autoFocus={Boolean(login.username)}
          />
          <input
            type="hidden"
            name="credentialId"
            value={auth?.selectedCredential ?? ''}
          />
          <div className="options">
            {realm.rememberMe && (
              <label className="check">
                <input
                  type="checkbox"
                  name="rememberMe"
                  defaultChecked={Boolean(login.rememberMe)}
                />
                Keep me signed in
              </label>
            )}
            {realm.resetPasswordAllowed && (
              <a href={url.loginResetCredentialsUrl}>Forgot your password?</a>
            )}
          </div>
          <button type="submit" className="button is-main">
            Sign in
          </button>
        </form>
      )}
      {!realm.password &&
        providers.map((provider) => (
          <ProviderButton key={provider.alias} provider={provider} />
        ))}
      {hasOtherWays ? (
        <p className="row">
          <button type="button" className="link" onClick={close}>
            Other ways to sign in
          </button>
        </p>
      ) : (
        createAccount
      )}
    </Page>
  )
}

const names = (providers: { displayName: string }[]) =>
  providers.map(({ displayName }) => displayName).join(' or ')

function LoginMessage({
  kcContext: { message, social },
  i18n: { msgStr },
  error,
}: LoginProps & { error: string }) {
  if (error) {
    // Also for a locked account. One that is switched off has its own error.
    const wrong = error === msgStr('invalidUserMessage')
    return (
      <Notice tone="problem" title={wrong && <Html>{error}</Html>}>
        {wrong ? (
          ' After several tries, wait a few minutes.'
        ) : (
          <Html>{error}</Html>
        )}
      </Notice>
    )
  }
  if (!message) return null
  // They pressed Cancel there, for example.
  const unfinished = social?.providers?.find(
    ({ displayName }) =>
      message.summary === msgStr('access-denied-when-idp-auth', displayName),
  )
  if (unfinished)
    return (
      <Notice
        tone="waiting"
        title={`You didn’t finish with ${unfinished.displayName}`}
      >
        Try again, or use your email.
      </Notice>
    )
  const sent = message.summary === msgStr('emailSentMessage')
  return (
    <Notice
      tone={message.type === 'error' ? 'problem' : sent ? 'waiting' : 'info'}
      title={sent && 'Check your email'}
    >
      <Html>{message.summary}</Html>
    </Notice>
  )
}
