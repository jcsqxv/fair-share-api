import { readFileSync } from 'node:fs'

import { expect, test } from 'vitest'

const read = (path: string) => readFileSync(path, 'utf8')

test('the local realm sends its emails with this theme', () => {
  const realm = JSON.parse(read('../docker/keycloak/fairshare-dev-realm.json'))

  expect(realm.emailTheme).toBe('fairshare')
})

test('each email with a button has its words, and takes the lifetime from Keycloak', () => {
  const messages = read('src/email/messages/messages_en.properties')

  for (const [page, name] of [
    ['email-verification', 'fairshareVerify'],
    ['password-reset', 'fairshareReset'],
    ['email-update-confirmation', 'fairshareNewEmail'],
    ['identity-provider-link', 'fairshareLink'],
  ]) {
    const template = read(`src/email/html/${page}.ftl`)
    for (const part of ['Title', 'Text', 'Button']) {
      expect(template).toContain(`msg("${name}${part}"`)
      expect(messages).toContain(`${name}${part}=`)
    }
    expect(template).toContain('linkExpirationFormatter(linkExpiration)')
    expect(messages).toMatch(new RegExp(`${name}Text=.*\\{0\\}`))
  }
})

test('the emails use only the colours of the sign-in pages', () => {
  const css = read('src/index.css')
  const colours = read('src/email/html/template.ftl').match(/#[0-9a-f]{6}/g)

  expect(colours).not.toBeNull()
  for (const colour of colours ?? []) expect(css).toContain(colour)
})
