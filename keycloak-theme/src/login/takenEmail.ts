import type { I18n } from './i18n'

/**
 * Whether Keycloak refuses an email because another account has it. It says so
 * twice, as the email is the username as well, and in the words for signing up.
 * Without an error there is no text, whatever Keycloakify's types say.
 */
export function isTaken(text: string | undefined, { msgStr }: I18n): boolean {
  if (!text) return false
  return [msgStr('emailExistsMessage'), msgStr('usernameExistsMessage')].some(
    (message) => text.includes(message),
  )
}
