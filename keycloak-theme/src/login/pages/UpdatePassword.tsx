import type { PasswordPolicies } from 'keycloakify/login/KcContext'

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
        <Field
          id="password-new"
          label={isNew ? 'New password' : 'Password'}
          help={passwordRules(passwordPolicies)}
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

/** The realm's own rules in words. Keycloak doesn't say if it has a list of common passwords. */
function passwordRules(policies: PasswordPolicies = {}): string | undefined {
  const { length, maxLength, notEmail } = policies
  const rules = [
    length && maxLength
      ? `${length} to ${maxLength} characters.`
      : length
        ? `At least ${length} characters.`
        : maxLength && `At most ${maxLength} characters.`,
    notEmail && 'Not your email.',
    length && 'A few words in a row work well.',
  ].filter(Boolean)
  return rules.join(' ') || undefined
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
