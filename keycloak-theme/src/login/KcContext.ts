import type { ExtendKcContext } from 'keycloakify/login'
import type { PasswordPolicies } from 'keycloakify/login/KcContext'

import type { KcEnvName, ThemeName } from '../kc.gen'

export type KcContextExtension = {
  themeName: ThemeName
  properties: Record<KcEnvName, string>
}

export type KcContextExtensionPerPage = {
  // Keycloak sends them, but Keycloakify's type for this page leaves them out.
  'login-update-password.ftl': {
    passwordPolicies?: PasswordPolicies
    username?: string
  }
}

export type KcContext = ExtendKcContext<
  KcContextExtension,
  KcContextExtensionPerPage
>

/** What Keycloak gives one page, such as `PageContext<'login.ftl'>`. */
export type PageContext<PageId extends KcContext['pageId']> = Extract<
  KcContext,
  { pageId: PageId }
>
