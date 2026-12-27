import { Html } from '../../components/Html'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'
import type { I18n } from '../i18n'

type InfoProps = { kcContext: PageContext<'info.ftl'>; i18n: I18n }

/** A message from Keycloak, such as "Email confirmed", with what comes next. */
export function Info({ kcContext, i18n: { advancedMsgStr } }: InfoProps) {
  const { actionUri, client, message, messageHeader, pageRedirectUri } =
    kcContext
  const title = messageHeader ? advancedMsgStr(messageHeader) : message.summary
  const steps = kcContext.requiredActions?.map((action) =>
    advancedMsgStr(`requiredAction.${action}`),
  )
  const back = pageRedirectUri ?? (actionUri ? undefined : client?.baseUrl)
  const next = back ?? actionUri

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
    </Page>
  )
}
