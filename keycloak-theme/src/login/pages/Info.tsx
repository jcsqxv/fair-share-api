import { Html } from '../../components/Html'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import { forgottenPassword } from '../forgottenPassword'
import type { I18n } from '../i18n'

type InfoProps = { kcContext: PageContext<'info.ftl'>; i18n: I18n }

/** A message from Keycloak, such as "Email confirmed", with what comes next. */
export function Info({ kcContext, i18n }: InfoProps) {
  const { advancedMsgStr, msgStr } = i18n
  const { actionUri, client, message, messageHeader, pageRedirectUri, url } =
    kcContext
  const title = messageHeader ? advancedMsgStr(messageHeader) : message.summary
  const steps = kcContext.requiredActions?.map((action) =>
    advancedMsgStr(`requiredAction.${action}`),
  )
  const back = pageRedirectUri ?? (actionUri ? undefined : client?.baseUrl)
  const next = back ?? actionUri
  // From the link in the email, opened again. Whoever left before the last step
  // has no password, and Keycloak doesn't say whether there is one.
  const isNewEmailSent =
    messageHeader === msgStr('emailUpdateConfirmationSentTitle')
  const isOldLink = message.summary === msgStr('emailVerifiedAlreadyMessage')

  return (
    <Page
      kcContext={kcContext}
      title={<Html>{title}</Html>}
      tabTitle={title}
      lead={
        (messageHeader || steps) && (
          <>
            {messageHeader && <Html>{message.summary}</Html>}{' '}
            {steps && <b>{steps.join(', ')}</b>}
          </>
        )
      }
    >
      {!kcContext.skipLink && next && (
        <a className="button is-main" href={next}>
          {back ? 'Go to FairShare' : 'Continue'}
        </a>
      )}
      {isNewEmailSent && <p className="row">Nothing there? Look in spam.</p>}
      {isOldLink && (
        <p className="row">
          No password yet?{' '}
          <a href={forgottenPassword(url.loginResetCredentialsUrl)}>
            Choose a password
          </a>
        </p>
      )}
    </Page>
  )
}
