import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'

type ResetPasswordProps = { kcContext: PageContext<'login-reset-password.ftl'> }

export function ResetPassword({ kcContext }: ResetPasswordProps) {
  const { auth, message, messagesPerField, url } = kcContext
  const error = messagesPerField.getFirstError('username')

  return (
    <Page
      kcContext={kcContext}
      title="Set a new password"
      lead="Enter your email and we’ll send you a link."
    >
      {message?.type === 'error' && !error && (
        <Notice tone="problem">
          <Html>{message.summary}</Html>
        </Notice>
      )}
      <form action={url.loginAction} method="post">
        <Field
          id="username"
          label="Email"
          type="text"
          inputMode="email"
          autoCapitalize="none"
          autoComplete="username"
          defaultValue={auth?.attemptedUsername ?? ''}
          error={error}
          autoFocus
        />
        <button type="submit" className="button is-main">
          Send me a link
        </button>
      </form>
      <p className="row">
        Remembered it? <a href={url.loginUrl}>Sign in</a>
      </p>
    </Page>
  )
}
