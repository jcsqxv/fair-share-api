import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'

type ConfirmProps = { kcContext: PageContext<'login.ftl'>; i18n: I18n }

/**
 * Keycloak's sign-in page for someone who is signed in, and has to show again
 * that it's them: to delete their account, or to change their email or password.
 */
export function Confirm({ kcContext, i18n }: ConfirmProps) {
  const { auth, hasNoPassword, realm, social, url } = kcContext
  const email = auth?.attemptedUsername
  // Only the ones that are linked to this person.
  const providers = social?.providers ?? []
  const names = providers.map((provider) => provider.displayName).join(' or ')
  const asksForPassword =
    realm.password && !(hasNoPassword && providers.length > 0)

  return (
    <Page
      kcContext={kcContext}
      title="Confirm it’s you"
      lead={
        asksForPassword ? (
          <>
            Enter the password for {email ? <b>{email}</b> : 'your account'} to
            go on{names && `, or continue with ${names}`}.
          </>
        ) : (
          <>
            {email ? (
              <>
                <b>{email}</b> signs in
              </>
            ) : (
              'You sign in'
            )}{' '}
            with {names}. Continue there to go on.
          </>
        )
      }
    >
      <ConfirmMessage kcContext={kcContext} i18n={i18n} />
      {asksForPassword && (
        <form action={url.loginAction} method="post">
          {email && (
            // Tells a password manager whose password this is. Keycloak knows,
            // and reads nothing by this name.
            <input
              type="text"
              name="account-email"
              autoComplete="username"
              value={email}
              readOnly
              hidden
            />
          )}
          <Field
            id="password"
            label="Password"
            type="password"
            autoComplete="current-password"
            aria-invalid={passwordError(kcContext) ? true : undefined}
            autoFocus
          />
          <input
            type="hidden"
            name="credentialId"
            value={auth?.selectedCredential ?? ''}
          />
          {realm.resetPasswordAllowed && (
            <div className="options">
              <a href={url.loginResetCredentialsUrl}>Forgot your password?</a>
            </div>
          )}
          <button type="submit" className="button is-main">
            Continue
          </button>
        </form>
      )}
      {providers.map((provider) => (
        <a
          key={provider.alias}
          className={asksForPassword ? 'button' : 'button is-main'}
          href={provider.loginUrl}
        >
          Continue with {provider.displayName}
        </a>
      ))}
      {/* Keycloak then answers the app with error=access_denied. A form of its
          own, so that Enter in the password field never cancels. */}
      <form action={url.loginAction} method="post">
        <div className="options">
          <button type="submit" className="link" name="cancel" value="true">
            Cancel
          </button>
        </div>
      </form>
    </Page>
  )
}

function passwordError({ messagesPerField }: ConfirmProps['kcContext']) {
  return messagesPerField.getFirstError('username', 'password')
}

function ConfirmMessage({ kcContext, i18n: { msgStr } }: ConfirmProps) {
  const error = passwordError(kcContext)
  if (error) {
    // Also for a locked account, as on the page for signing in.
    const wrong = error === msgStr('invalidUserMessage')
    return (
      <Notice tone="problem" title={wrong && 'That password isn’t right.'}>
        {wrong ? (
          'After several tries, wait a few minutes.'
        ) : (
          <Html>{error}</Html>
        )}
      </Notice>
    )
  }

  const { message } = kcContext
  // The title says it already.
  if (!message || message.summary === msgStr('reauthenticate')) return null
  const sent = message.summary === msgStr('emailSentMessage')
  const tookTooLong = [
    msgStr('expiredCodeMessage'),
    msgStr('loginTimeout'),
  ].includes(message.summary)
  return (
    <Notice
      tone={message.type === 'error' ? 'problem' : sent ? 'waiting' : 'info'}
      title={sent && 'Check your email'}
    >
      {tookTooLong ? (
        'That took too long. Nothing has changed yet.'
      ) : sent ? (
        'A link to set a new password is on its way.'
      ) : (
        <Html>{message.summary}</Html>
      )}
    </Notice>
  )
}
