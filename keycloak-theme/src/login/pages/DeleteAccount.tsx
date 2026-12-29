import { Html } from '../../components/Html'
import { Notice } from '../../components/Notice'
import { Page } from '../../components/Page'
import type { PageContext } from '../KcContext'

type DeleteAccountProps = {
  kcContext: PageContext<'delete-account-confirm.ftl'>
}

/** Where the app sends someone once their account there is deleted. */
export function DeleteAccount({ kcContext }: DeleteAccountProps) {
  const { message, triggered_from_aia: canCancel, url } = kcContext

  return (
    <Page
      kcContext={kcContext}
      title="Delete your sign-in"
      lead="Your FairShare account is deleted. This removes your email and password as well. It can’t be undone."
    >
      {message?.type === 'error' && (
        <Notice tone="problem">
          <Html>{message.summary}</Html>
        </Notice>
      )}
      <form action={url.loginAction} method="post">
        <button type="submit" className="button is-main">
          Delete my sign-in
        </button>
        {canCancel && (
          <button
            type="submit"
            className="button"
            name="cancel-aia"
            value="true"
          >
            Keep it
          </button>
        )}
      </form>
    </Page>
  )
}
