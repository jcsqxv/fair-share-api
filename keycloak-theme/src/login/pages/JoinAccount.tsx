import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'

type JoinAccountProps = {
  kcContext: PageContext<'login.ftl'> & { joinsAccount: string }
  i18n: I18n
}

/**
 * Keycloak's sign-in page for someone who came with Google, and whose email has
 * an account with a password: entering it once joins the two.
 */
export function JoinAccount({ kcContext, i18n: { msgStr } }: JoinAccountProps) {
  const { auth, joinsAccount, login, messagesPerField, url } = kcContext
  const error = messagesPerField.getFirstError('username', 'password')
  // Also for a locked account, as on the page for signing in.
  const wrong = error === msgStr('invalidUserMessage')

  return (
    <Page
      kcContext={kcContext}
      title="You already have an account"
      lead={
        <>
          <b>{joinsAccount}</b> has a password here. Enter it once, and from
          then on you can use Google too.
        </>
      }
    >
      {error && (
        <Notice tone="problem" title={wrong && 'That password isn’t right.'}>
          {wrong ? (
            'After several tries, wait a few minutes.'
          ) : (
            <Html>{error}</Html>
          )}
        </Notice>
      )}
      <form action={url.loginAction} method="post">
        {/* Also tells a password manager whose password this is. */}
        <input
          type="text"
          name="username"
          autoComplete="username"
          value={login.username ?? joinsAccount}
          readOnly
          hidden
        />
        <Field
          id="password"
          label="Password"
          type="password"
          autoComplete="current-password"
          aria-invalid={error ? true : undefined}
          autoFocus
        />
        <input
          type="hidden"
          name="credentialId"
          value={auth?.selectedCredential ?? ''}
        />
        <button type="submit" className="button is-main">
          Add Google and sign in
        </button>
      </form>
      {/* A form of its own, so that Enter in the password field never sends it. */}
      <form action={url.loginAction} method="post">
        <p className="row">
          Don’t know it?{' '}
          <button type="submit" className="link" name="byEmail" value="true">
            Email me a link instead
          </button>
        </p>
      </form>
      <p className="row">
        <a href={url.loginRestartFlowUrl}>Cancel</a>
      </p>
    </Page>
  )
}
