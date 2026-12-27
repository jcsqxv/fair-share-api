import { kcSanitize } from 'keycloakify/lib/kcSanitize'

/** A message from Keycloak, which may hold escaped characters or simple tags. */
export function Html({ children }: { children: string }) {
  return <span dangerouslySetInnerHTML={{ __html: kcSanitize(children) }} />
}
