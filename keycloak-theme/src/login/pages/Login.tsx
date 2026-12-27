import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'

type LoginProps = { kcContext: PageContext<'login.ftl'>; i18n: I18n }

export function Login({ kcContext, i18n }: LoginProps) {
  const { auth, login, messagesPerField, realm, social, url } = kcContext
  const error = messagesPerField.getFirstError('username', 'password')
  const invalid = error ? true : undefined

  return (
    <Page kcContext={kcContext} title="Sign in">
      <LoginMessage kcContext={kcContext} i18n={i18n} error={error} />
      {realm.password && (
        <form action={url.loginAction} method="post">
          {!kcContext.usernameHidden && (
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
          )}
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
          <div className="row is-spread">
            {realm.rememberMe && !kcContext.usernameHidden && (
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
      {social?.providers?.map((provider) => (
        <a key={provider.alias} className="button" href={provider.loginUrl}>
          Continue with {provider.displayName}
        </a>
      ))}
      {realm.registrationAllowed && !kcContext.registrationDisabled && (
        <p className="row">
          New here? <a href={url.registrationUrl}>Create an account</a>
        </p>
      )}
    </Page>
  )
}

function LoginMessage({
  kcContext: { message, realm },
  i18n: { msgStr },
  error,
}: LoginProps & { error: string }) {
  if (error) {
    // Keycloak also sends an account that is switched off here.
    const wrong = error === msgStr('invalidUserMessage')
    return (
      <Notice tone="problem" title={wrong && <Html>{error}</Html>}>
        {!wrong && <Html>{error}</Html>}
        {wrong && realm.resetPasswordAllowed
          ? 'Check both, or set a new password.'
          : wrong && 'Check both and try again.'}
      </Notice>
    )
  }
  if (!message) return null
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
