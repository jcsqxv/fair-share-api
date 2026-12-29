import type { ExtendKcContext } from 'keycloakify/login'
import type { PasswordPolicies } from 'keycloakify/login/KcContext'

import type { KcEnvName, ThemeName } from '../kc.gen'

export type KcContextExtension = {
  themeName: ThemeName
  properties: Record<KcEnvName, string>
}

export type KcContextExtensionPerPage = {
  // From sign-up-limit, about someone who has to confirm that it's them.
  'login.ftl': { hasNoPassword?: boolean }
  // Keycloak sends all of these, but Keycloakify's types leave them out.
  'register.ftl': { client: { baseUrl?: string } }
  'login-verify-email.ftl': {
    client: { baseUrl?: string }
    url: { loginResetCredentialsUrl: string }
  }
  'info.ftl': { url: { loginResetCredentialsUrl: string } }
  // Keycloak has no user to send when it can't tell who is asking.
  'update-email.ftl': {
    user?: { email?: string; attributes?: Record<string, string> }
  }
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
