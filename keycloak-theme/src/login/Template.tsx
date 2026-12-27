import type { TemplateProps } from 'keycloakify/login/TemplateProps'

import { Html } from '../components/Html'
import { Notice } from '../components/Notice'
import { Page } from '../components/Page'
import type { KcContext } from './KcContext'
import type { I18n } from './i18n'

/** Puts Keycloak's own pages, which the design doesn't cover, in the frame. */
export default function Template({
  kcContext,
  i18n: { msg },
  headerNode,
  documentTitle,
  displayMessage = true,
  displayInfo = false,
  infoNode,
  socialProvidersNode,
  children,
}: TemplateProps<KcContext, I18n>) {
  const { auth, isAppInitiatedAction, message, url } = kcContext
  const showsMessage =
    displayMessage &&
    message !== undefined &&
    (message.type !== 'warning' || !isAppInitiatedAction)

  return (
    <Page kcContext={kcContext} title={headerNode} tabTitle={documentTitle}>
      {auth?.showUsername && !auth.showResetCredentials && (
        <p className="row">
          {auth.attemptedUsername}
          <a href={url.loginRestartFlowUrl}>{msg('restartLoginTooltip')}</a>
        </p>
      )}
      {showsMessage && (
        <Notice tone={message.type === 'error' ? 'problem' : 'info'}>
          <Html>{message.summary}</Html>
        </Notice>
      )}
      {children}
      {auth?.showTryAnotherWayLink && (
        <form action={url.loginAction} method="post">
          <button
            type="submit"
            className="button"
            name="tryAnotherWay"
            value="on"
          >
            {msg('doTryAnotherWay')}
          </button>
        </form>
      )}
      {socialProvidersNode}
      {displayInfo && infoNode}
    </Page>
  )
}
