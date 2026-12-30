import { render } from '@testing-library/react'
import {
  createGetKcContextMock,
  type Attribute,
} from 'keycloakify/login/KcContext'

import { kcEnvDefaults, themeNames } from '../kc.gen'
import type { KcContext, KcContextExtensionPerPage } from '../login/KcContext'
import KcPage from '../login/KcPage'

const loginResetCredentialsUrl =
  '/realms/x/login-actions/reset-credentials?client_id=web&tab_id=mine&client_data=abc'

const kcContextExtensionPerPage: KcContextExtensionPerPage = {
  'login.ftl': { client: { baseUrl: 'https://app.example.com/' } },
  'login-idp-link-email.ftl': {},
  'register.ftl': { client: { baseUrl: 'https://app.example.com/' } },
  'login-update-password.ftl': {},
  'login-verify-email.ftl': { client: {}, url: { loginResetCredentialsUrl } },
  'info.ftl': { url: { loginResetCredentialsUrl } },
  'update-email.ftl': {},
}

export const { getKcContextMock } = createGetKcContextMock({
  kcContextExtension: {
    themeName: themeNames[0]!,
    properties: { ...kcEnvDefaults },
  },
  kcContextExtensionPerPage,
  // As the imported realm is set up.
  overrides: {
    realm: {
      name: 'fairshare-dev',
      displayName: 'FairShare',
      registrationEmailAsUsername: true,
    },
  },
})

/** Errors by field, answered the way Keycloak answers them. */
export function fieldErrors(errors: Record<string, string>) {
  const first = (...names: string[]) =>
    names.map((name) => errors[name]).find(Boolean) ?? ''
  return {
    existsError: (...names: string[]) => first(...names) !== '',
    getFirstError: first,
    get: first,
    exists: (name: string) => first(name) !== '',
    printIfExists: <T,>(name: string, text: T) =>
      first(name) ? text : undefined,
  }
}

function attribute(name: string, value?: string): Attribute {
  return {
    name,
    displayName: name,
    required: true,
    readOnly: false,
    value,
    validators: {},
    annotations: {},
    html5DataAnnotations: {},
  }
}

/** The register page, asking for the given fields only. */
export function registerContext(values: Record<string, string> = {}) {
  const kcContext = getKcContextMock({
    pageId: 'register.ftl',
    overrides: { passwordRequired: false },
  })
  kcContext.profile.attributesByName = Object.fromEntries(
    ['email', 'firstName'].map((name) => [name, attribute(name, values[name])]),
  )
  return kcContext
}

export function showPage(kcContext: KcContext) {
  return render(<KcPage kcContext={kcContext} />)
}
