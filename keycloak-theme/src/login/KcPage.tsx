import { lazy, Suspense } from 'react'
import type { ClassKey } from 'keycloakify/login'

import type { KcContext } from './KcContext'
import { useI18n } from './i18n'
import { Confirm } from './pages/Confirm'
import { DeleteAccount } from './pages/DeleteAccount'
import { Info } from './pages/Info'
import { JoinAccount } from './pages/JoinAccount'
import { JoinByEmail } from './pages/JoinByEmail'
import { Login } from './pages/Login'
import { ErrorPage, PageExpired } from './pages/Problem'
import { asksOnlyForNameAndEmail, Register } from './pages/Register'
import { ResetPassword } from './pages/ResetPassword'
import { UpdateEmail } from './pages/UpdateEmail'
import { UpdatePassword } from './pages/UpdatePassword'
import { VerifyEmail } from './pages/VerifyEmail'
import { lacksOnlyAName, YourName } from './pages/YourName'
import Template from './Template'

const DefaultPage = lazy(() => import('keycloakify/login/DefaultPage'))
const UserProfileFormFields = lazy(
  () => import('keycloakify/login/UserProfileFormFields'),
)

export default function KcPage({ kcContext }: { kcContext: KcContext }) {
  const { i18n } = useI18n({ kcContext })

  switch (kcContext.pageId) {
    case 'login.ftl':
      // Keycloak's page has the passkey script, which this design doesn't.
      if (kcContext.enableWebAuthnConditionalUI) break
      if (kcContext.joinsAccount)
        return (
          <JoinAccount
            kcContext={{ ...kcContext, joinsAccount: kcContext.joinsAccount }}
            i18n={i18n}
          />
        )
      // Hidden, because Keycloak knows already who it is.
      if (kcContext.usernameHidden)
        return <Confirm kcContext={kcContext} i18n={i18n} />
      return <Login kcContext={kcContext} i18n={i18n} />
    case 'register.ftl':
      if (!asksOnlyForNameAndEmail(kcContext)) break
      return <Register kcContext={kcContext} />
    case 'login-idp-link-email.ftl':
      return <JoinByEmail kcContext={kcContext} />
    case 'idp-review-user-profile.ftl':
      if (!lacksOnlyAName(kcContext)) break
      return <YourName kcContext={kcContext} />
    case 'login-verify-email.ftl':
      return <VerifyEmail kcContext={kcContext} i18n={i18n} />
    case 'login-reset-password.ftl':
      return <ResetPassword kcContext={kcContext} />
    case 'login-update-password.ftl':
      return <UpdatePassword kcContext={kcContext} i18n={i18n} />
    case 'update-email.ftl':
      return <UpdateEmail kcContext={kcContext} i18n={i18n} />
    case 'delete-account-confirm.ftl':
      return <DeleteAccount kcContext={kcContext} />
    case 'error.ftl':
      return <ErrorPage kcContext={kcContext} i18n={i18n} />
    case 'info.ftl':
      return <Info kcContext={kcContext} i18n={i18n} />
    case 'login-page-expired.ftl':
      return <PageExpired kcContext={kcContext} />
  }

  return (
    <Suspense>
      <DefaultPage
        kcContext={kcContext}
        i18n={i18n}
        classes={classes}
        Template={Template}
        doUseDefaultCss={false}
        UserProfileFormFields={UserProfileFormFields}
        doMakeUserConfirmPassword
      />
    </Suspense>
  )
}

/** This theme's look for the parts of Keycloak's own pages. */
const classes = {
  kcFormGroupClass: 'field',
  kcLabelClass: 'label',
  kcInputClass: 'input',
  kcInputGroup: 'password',
  kcInputErrorMessageClass: 'error',
  kcInputHelperTextBeforeClass: 'help',
  kcInputHelperTextAfterClass: 'help',
  kcButtonClass: 'button',
  kcButtonPrimaryClass: 'is-main',
  kcFormSocialAccountListClass: 'list',
  kcFormSocialAccountListButtonClass: 'button',
  kcSelectAuthListClass: 'list',
  kcSelectAuthListItemClass: 'button',
} satisfies { [key in ClassKey]?: string }
