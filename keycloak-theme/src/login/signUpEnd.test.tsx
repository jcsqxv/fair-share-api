import { act, fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { goTo } from '../components/goTo'
import { getKcContextMock, showPage } from '../test/showPage'

vi.mock('../components/goTo', () => ({ goTo: vi.fn() }))

const STEP = '/realms/x/login-actions/required-action'
const MINUTE = 60_000
const ELSEWHERE = 'Carry on where you opened the link'
const RAN_OUT = 'This page has run out'

/** A page as Keycloak sends it. */
const page = (pageId: string, status = 200) =>
  new Response(`const kcContext = {\n    "pageId": "${pageId}",\n}`, { status })
const waiting = () => page('login-verify-email')
const refused = () => page('error', 400)

const ask = vi.fn<(address: string) => Promise<Response>>()
let visibility: DocumentVisibilityState

const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))
const setVisibility = (state: DocumentVisibilityState) =>
  act(async () => {
    visibility = state
    document.dispatchEvent(new Event('visibilitychange'))
    await vi.advanceTimersByTimeAsync(0)
  })
const title = () => screen.getByRole('heading', { level: 1 }).textContent

async function show(email = 'ama@example.com') {
  const shown = showPage(
    getKcContextMock({
      pageId: 'login-verify-email.ftl',
      overrides: {
        user: { email },
        client: { baseUrl: 'http://localhost:3000/' },
      },
    }),
  )
  await pass(0)
  return shown
}

beforeEach(() => {
  vi.useFakeTimers()
  visibility = 'visible'
  vi.spyOn(document, 'visibilityState', 'get').mockImplementation(
    () => visibility,
  )
  ask.mockReset().mockImplementation(async () => waiting())
  vi.stubGlobal('fetch', ask)
  window.history.replaceState(
    null,
    '',
    `${STEP}?execution=VERIFY_EMAIL&client_id=web&tab_id=mine`,
  )
})
afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.mocked(goTo).mockClear()
})

describe('while the person looks for the email', () => {
  it('asks every 5 seconds which step Keycloak is on', async () => {
    await show()
    expect(ask).not.toHaveBeenCalled()

    await pass(15_000)
    expect(ask).toHaveBeenCalledTimes(3)
    expect(ask).toHaveBeenCalledWith(
      `${window.location.origin}${STEP}?client_id=web&tab_id=mine`,
      expect.objectContaining({ cache: 'no-store' }),
    )
    expect(title()).toBe('Check your email')
    expect(goTo).not.toHaveBeenCalled()
  })

  it('never asks while it is hidden, and at once when it is back', async () => {
    await show()
    await setVisibility('hidden')
    await pass(5 * MINUTE)
    expect(ask).not.toHaveBeenCalled()

    await setVisibility('visible')
    expect(ask).toHaveBeenCalledTimes(1)
    await pass(5_000)
    expect(ask).toHaveBeenCalledTimes(2)
  })

  it('doesn’t ask again before it has an answer', async () => {
    ask.mockImplementation(() => new Promise(() => {}))
    await show()
    await pass(9_000)
    expect(ask).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['is out of reach', () => Promise.reject(new TypeError('Failed to fetch'))],
    ['has trouble', async () => page('error', 500)],
    ['is behind something else', async () => new Response('Bad gateway')],
    // The other tab of this browser leads this one on.
    ['is on the password', async () => page('login-update-password')],
  ])('shows nothing when Keycloak %s', async (_, answer) => {
    ask.mockImplementation(answer)
    await show()
    await pass(20_000)

    expect(ask).toHaveBeenCalledTimes(4)
    expect(title()).toBe('Check your email')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(goTo).not.toHaveBeenCalled()
  })

  it('stops when the page is gone', async () => {
    ;(await show()).unmount()
    await pass(MINUTE)
    expect(ask).not.toHaveBeenCalled()
  })
})

describe('once the link was opened in another browser', () => {
  it.each([
    ['refuses the address', refused],
    ['offers to sign in', () => page('login')],
  ])('says where to carry on when Keycloak %s', async (_, answer) => {
    await show()
    ask.mockImplementation(async () => answer())
    await pass(5_000)

    expect(title()).toBe(ELSEWHERE)
    expect(screen.getByRole('status')).toHaveTextContent(
      'If you haven’t chosen a password yet, choose it there. Then you can sign in here too.',
    )
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute(
      'href',
      'http://localhost:3000/',
    )
    // Without the sign-up that is over
    expect(
      screen.getByRole('link', { name: 'Choose a password' }),
    ).toHaveAttribute(
      'href',
      '/realms/x/login-actions/reset-credentials?client_id=web',
    )
    expect(document.body).not.toHaveTextContent('ama@example.com')
    expect(goTo).not.toHaveBeenCalled()

    await pass(MINUTE)
    expect(ask).toHaveBeenCalledTimes(1)
  })

  it('says the same after "I’ve opened the link"', async () => {
    ask.mockImplementation(async () => refused())
    await show()
    fireEvent.click(screen.getByText('I’ve opened the link'))
    await pass(0)

    expect(title()).toBe(ELSEWHERE)
    expect(goTo).not.toHaveBeenCalled()
  })
})

it.each([
  ['the sign-up goes on', async () => page('login-update-password')],
  ['Keycloak doesn’t answer', () => Promise.reject(new TypeError())],
])('"I’ve opened the link" goes on when %s', async (_, answer) => {
  ask.mockImplementation(answer)
  await show()
  fireEvent.click(screen.getByText('I’ve opened the link'))
  await pass(0)

  expect(goTo).toHaveBeenCalledExactlyOnceWith(
    `${window.location.origin}${STEP}?client_id=web&tab_id=mine`,
  )
})

describe('once the time is over', () => {
  it('says so, with the same two ways on, and stops asking', async () => {
    await show()
    await pass(30 * MINUTE)
    expect(title()).toBe(RAN_OUT)
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeVisible()
    expect(
      screen.getByRole('link', { name: 'Choose a password' }),
    ).toBeVisible()

    ask.mockClear()
    await pass(10 * MINUTE)
    expect(ask).not.toHaveBeenCalled()
  })

  it('says so without asking when someone comes back later', async () => {
    await show()
    await setVisibility('hidden')
    await pass(45 * MINUTE)
    await setVisibility('visible')

    expect(title()).toBe(RAN_OUT)
    expect(ask).not.toHaveBeenCalled()
  })

  it('knows when Keycloak was a little earlier', async () => {
    await show()
    await pass(29.5 * MINUTE)
    ask.mockImplementation(async () => refused())
    await pass(5_000)
    expect(title()).toBe(RAN_OUT)
  })

  it('counts from the first time the page was shown', async () => {
    ;(await show()).unmount()
    await pass(20 * MINUTE)
    await show()
    await pass(10 * MINUTE)
    expect(title()).toBe(RAN_OUT)
  })

  it('counts anew after starting again with another address', async () => {
    ;(await show()).unmount()
    await pass(20 * MINUTE)
    await show('kofi@example.com')
    await pass(20 * MINUTE)
    expect(title()).toBe('Check your email')
  })
})
