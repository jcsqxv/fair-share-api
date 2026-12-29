import { Field } from '../../components/Field'
import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import { currentStep } from '../signUpEnd'
import type { I18n } from '../i18n'
import { isTaken } from '../takenEmail'

type UpdateEmailProps = {
  kcContext: PageContext<'update-email.ftl'>
  i18n: I18n
}

/**
 * Where the app sends someone to change their email. Keycloak also shows it at
 * every sign-in while a link it sent is waiting to be opened, until the person
 * opens the link or keeps the email they have.
 */
export function UpdateEmail({ kcContext, i18n }: UpdateEmailProps) {
  const { isAppInitiatedAction, message, messagesPerField, profile, url } =
    kcContext
  // Not `user.email`: once something was sent, that is what was typed.
  const current = kcContext.user?.attributes?.email
  const pending = kcContext.user?.attributes?.['kc.email.pending']
  // Keycloak fills in the email they have when there is no other.
  const asked = profile.attributesByName.email?.value
  const entered = asked === current ? undefined : asked
  const error = messagesPerField.getFirstError('email')
  const isWaiting = Boolean(pending) && !error

  return (
    <Page
      kcContext={kcContext}
      title={isWaiting ? 'Check your email' : 'Change your email'}
      lead={
        isWaiting ? (
          <>
            We sent a link to <b>{pending}</b>. Your email changes once you open
            it. You can have it sent again, or enter another address.
          </>
        ) : (
          <>
            {current && (
              <>
                You sign in with <b>{current}</b> now.{' '}
              </>
            )}
            We’ll send a link to the new address, and nothing changes until you
            open it.
          </>
        )
      }
    >
      {message?.type === 'error' && !error && (
        <Notice tone="problem">
          <Html>{message.summary}</Html>
        </Notice>
      )}
      <form action={url.loginAction} method="post">
        <Field
          id="email"
          label="New email"
          type="email"
          autoComplete="email"
          defaultValue={entered ?? ''}
          error={
            isTaken(error, i18n)
              ? 'Another account already uses this email. Enter another one.'
              : error
          }
          autoFocus={!isWaiting}
        />
        <button type="submit" className="button is-main">
          {isWaiting ? 'Send it again' : 'Send me the link'}
        </button>
        {isAppInitiatedAction && (
          <p className="row">
            <button
              type="submit"
              className="link"
              name="cancel-aia"
              value="true"
              formNoValidate
            >
              Keep my email
            </button>
          </p>
        )}
      </form>
      {isWaiting && (
        <p className="row">
          Opened it already? <a href={currentStep()}>Carry on</a>
        </p>
      )}
      {!isAppInitiatedAction && current && (
        // Keycloak offers no way to cancel here. Sending the email they have
        // makes it forget the other one, and the link that was sent.
        <form action={url.loginAction} method="post">
          <input type="hidden" name="email" value={current} />
          <p className="row">
            <button type="submit" className="link">
              Keep my email
            </button>
          </p>
        </form>
      )}
    </Page>
  )
}
