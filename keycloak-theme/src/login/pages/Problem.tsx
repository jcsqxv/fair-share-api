import { Html } from '../../components/Html'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'
import { isTaken } from '../takenEmail'

type ErrorPageProps = { kcContext: PageContext<'error.ftl'>; i18n: I18n }

export function ErrorPage({ kcContext, i18n }: ErrorPageProps) {
  const { msgStr } = i18n
  const { client, message, skipLink, url } = kcContext
  const linkRanOut = [
    msgStr('expiredActionTokenNoSessionMessage'),
    msgStr('expiredActionTokenSessionExistsMessage'),
    msgStr('expiredActionMessage'),
  ].includes(message.summary)
  const back = client?.baseUrl ?? url.loginUrl

  return (
    <Page
      kcContext={kcContext}
      title={linkRanOut ? 'That link has run out' : 'That didn’t work'}
      lead={
        linkRanOut ? (
          'Links work once, and only for a short time. Sign in and we’ll send a new one.'
        ) : isTaken(message.summary, i18n) ? (
          // Someone else took it between the email and opening its link.
          'Another account uses this email now, so yours hasn’t changed.'
        ) : (
          <Html>{message.summary}</Html>
        )
      }
    >
      {!skipLink && back && (
        <a className="button is-main" href={back}>
          Back to sign in
        </a>
      )}
    </Page>
  )
}

type PageExpiredProps = { kcContext: PageContext<'login-page-expired.ftl'> }

export function PageExpired({ kcContext }: PageExpiredProps) {
  const { url } = kcContext
  return (
    <Page
      kcContext={kcContext}
      title="This page has run out"
      lead="It was open for too long, or was already used."
    >
      <a className="button is-main" href={url.loginRestartFlowUrl}>
        Start again
      </a>
      <p className="row">
        Or <a href={url.loginAction}>carry on where you were</a>
      </p>
    </Page>
  )
}
