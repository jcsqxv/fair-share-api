import { Field } from '../../components/Field'
import { Frame, Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'
import { useWhereToFinish } from '../signUpTabs'

type UpdatePasswordProps = {
  kcContext: PageContext<'login-update-password.ftl'>
  i18n: I18n
}

export function UpdatePassword({ kcContext, i18n }: UpdatePasswordProps) {
  const { isAppInitiatedAction, message, messagesPerField, passwordPolicies } =
    kcContext
  // The one value here that holds it, after signing up and after a reset. An
  // account made by hand can have another username, and then there is none.
  const email = kcContext.username?.includes('@')
    ? kcContext.username
    : undefined
  const isNew = isAppInitiatedAction || wasForgotten(message?.summary, i18n)
  const confirmError = messagesPerField.getFirstError('password-confirm')
  // Keycloak ties a refusal by the realm's rules to no field.
  const error =
    messagesPerField.getFirstError('password') ||
    (message?.type === 'error' && !confirmError ? message.summary : '')
  const place = useWhereToFinish({
    isSignUp: !isNew,
    isFirstLook: message?.summary === i18n.msgStr('updatePasswordMessage'),
  })

  if (!place) return null
  if (place === 'elsewhere')
    // Without Keycloak's scripts, which would open the app here as well once
    // the person has finished in the other tab.
    return (
      <Frame
        title="Email confirmed"
        lead="You can close this tab. Carry on where you signed up."
      />
    )

  return (
    <Page
      kcContext={kcContext}
      title={isNew ? 'Choose a new password' : 'Choose a password'}
      lead={!isNew && 'Your email is confirmed. This is the last step.'}
    >
      <form action={kcContext.url.loginAction} method="post">
        {email && (
          // Says whose password this is, to the person and to a password
          // manager. Keycloak reads nothing by this name.
          <div className="field is-account">
            <label className="label" htmlFor="account-email">
              Email
            </label>
            <div className="account">
              <span className="account-shown" aria-hidden="true">
                {email}
              </span>
              <input
                id="account-email"
                name="account-email"
                className="input"
                type="email"
                autoComplete="username"
                value={email}
                readOnly
              />
            </div>
          </div>
        )}
        <Field
          id="password-new"
          label={isNew ? 'New password' : 'Password'}
          help={<PasswordHelp length={passwordPolicies?.length} />}
          data-min-length={passwordPolicies?.length}
          type="password"
          autoComplete="new-password"
          error={error}
          autoFocus
        />
        <Field
          id="password-confirm"
          label={isNew ? 'New password again' : 'Password again'}
          type="password"
          autoComplete="new-password"
          error={confirmError}
        />
        {isNew && (
          <label className="check">
            <input
              type="checkbox"
              name="logout-sessions"
              value="on"
              defaultChecked
            />
            Sign out everywhere else
          </label>
        )}
        <button type="submit" className="button is-main">
          {isNew ? 'Save password' : 'Finish'}
        </button>
        {isAppInitiatedAction && (
          <button
            type="submit"
            className="button"
            name="cancel-aia"
            value="true"
            formNoValidate
          >
            Cancel
          </button>
        )}
      </form>
    </Page>
  )
}

/** The length is the realm's. A realm without one gets only the advice. */
function PasswordHelp({ length }: { length?: number }) {
  return (
    <>
      {Boolean(length) && (
        <>
          <b>At least {length} characters.</b>{' '}
        </>
      )}
      Let your password manager make one, or use 4 random words.
    </>
  )
}

const REASON = 'fairshare-password-reason'

/**
 * Whether the person forgot their password, rather than never having had one.
 * Only Keycloak's first message tells, and an error replaces it, so the tab
 * remembers the answer for the next attempt.
 */
function wasForgotten(summary: string | undefined, { msgStr }: I18n): boolean {
  const reason =
    summary === msgStr('resetPasswordMessage')
      ? 'forgotten'
      : summary === msgStr('updatePasswordMessage')
        ? 'first'
        : undefined
  try {
    if (reason) sessionStorage.setItem(REASON, reason)
    return (reason ?? sessionStorage.getItem(REASON)) === 'forgotten'
  } catch {
    // The browser keeps nothing for this site.
    return reason === 'forgotten'
  }
}
