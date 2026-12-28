/**
 * The page for a forgotten password, for someone whose sign-up is over.
 * Keycloak's own address names that sign-up and then only leads to signing in.
 * With just the app in it, Keycloak starts afresh.
 */
export function forgottenPassword(loginResetCredentialsUrl: string): string {
  const [path, query] = loginResetCredentialsUrl.split('?')
  const clientId = new URLSearchParams(query).get('client_id')
  return clientId
    ? `${path}?${new URLSearchParams({ client_id: clientId })}`
    : path!
}
