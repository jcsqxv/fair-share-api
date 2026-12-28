import { act, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { goTo } from '../components/goTo'
import { fieldErrors, getKcContextMock, showPage } from '../test/showPage'

vi.mock('../components/goTo', () => ({ goTo: vi.fn() }))

const STEP = '/realms/x/login-actions/required-action'
const title = (name: string) => screen.findByRole('heading', { level: 1, name })
const pause = (ms: number) =>
  act(() => new Promise((resolve) => setTimeout(resolve, ms)))

/** Another tab of the same browser, answering when it waits for a sign-up. */
let otherTab: BroadcastChannel
let heard: unknown[]
function openOtherTab(waitingFor?: string) {
  otherTab = new BroadcastChannel('fairshare-sign-up')
  heard = []
  otherTab.onmessage = ({ data }) => {
    heard.push(data)
    if (data.type === 'opened' && data.tabId === waitingFor)
      otherTab.postMessage({ type: 'here', tabId: waitingFor })
  }
}

function at(address: string) {
  window.history.replaceState(null, '', address)
}

function showPassword(summary: string, overrides = {}) {
  return showPage(
    getKcContextMock({
      pageId: 'login-update-password.ftl',
      overrides: { message: { type: 'warning', summary }, ...overrides },
    }),
  )
}
const showFirstPassword = () =>
  showPassword('Choose a password to finish your account.')

const showCheckEmail = () =>
  showPage(
    getKcContextMock({
      pageId: 'login-verify-email.ftl',
      overrides: { user: { email: 'ama@example.com' } },
    }),
  )

beforeEach(() => at(`${STEP}?client_id=web&tab_id=mine`))
afterEach(() => {
  otherTab?.close()
  vi.unstubAllGlobals()
  vi.mocked(goTo).mockClear()
})

describe('the tab the link opened', () => {
  it('only says the email is confirmed when the first tab is waiting', async () => {
    openOtherTab('mine')
    showFirstPassword()

    await title('Email confirmed')
    await waitFor(() =>
      expect(document.title).toBe('Email confirmed · FairShare'),
    )
    expect(
      screen.getByText('You can close this tab. Carry on where you signed up.'),
    ).toBeVisible()
    expect(screen.queryByLabelText('Password')).not.toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    // Nothing about the person or the link
    expect(heard).toEqual([{ type: 'opened', tabId: 'mine' }])
  })

  it('stays there, without the script that follows a finished sign-in', async () => {
    document.head.querySelectorAll('script').forEach((one) => one.remove())
    openOtherTab('mine')
    showFirstPassword()

    await title('Email confirmed')
    expect(document.head.innerHTML).not.toContain('startSessionPolling')
  })

  it('shows no form while it waits for an answer', async () => {
    openOtherTab()
    showFirstPassword()

    await pause(200)
    expect(screen.queryByRole('heading')).not.toBeInTheDocument()
    await title('Choose a password')
  })

  it.each([
    ['no tab is waiting', undefined],
    ['another sign-up is waiting', 'theirs'],
  ])('asks for the password when %s', async (_, waitingFor) => {
    openOtherTab(waitingFor)
    showFirstPassword()

    await title('Choose a password')
    expect(screen.getByLabelText('Password')).toHaveFocus()
    expect(heard).toHaveLength(1)
  })

  it('asks for the password in a browser that can’t reach other tabs', async () => {
    vi.stubGlobal('BroadcastChannel', undefined)
    showFirstPassword()

    await title('Choose a password')
  })

  it('asks for the password when the address names no sign-up', async () => {
    openOtherTab('mine')
    at(STEP)
    showFirstPassword()

    await title('Choose a password')
    expect(heard).toEqual([])
  })

  it('says it again when it is loaded again', async () => {
    openOtherTab('mine')
    const { unmount } = showFirstPassword()
    await title('Email confirmed')
    unmount()

    showFirstPassword()
    await title('Email confirmed')
  })

  it('shows a mistake in the password at once', async () => {
    openOtherTab('mine')
    showFirstPassword().unmount()
    await pause(20)
    heard = []

    showPassword('Use at least 15 characters.', {
      message: { type: 'error', summary: 'Use at least 15 characters.' },
      messagesPerField: fieldErrors({
        password: 'Use at least 15 characters.',
      }),
    })
    await title('Choose a password')
    await pause(50)
    expect(heard).toEqual([])
  })
})

describe('a forgotten password', () => {
  it('is never handed to another tab', async () => {
    openOtherTab('mine')
    showPassword('Choose a new password.')

    await title('Choose a new password')
    await pause(50)
    expect(heard).toEqual([])
  })
})

describe('the tab where the person signed up', () => {
  const ask = (tabId: string) =>
    act(async () => {
      otherTab.postMessage({ type: 'opened', tabId })
      await new Promise((resolve) => setTimeout(resolve, 50))
    })

  it('goes on by itself once the link is opened', async () => {
    openOtherTab()
    showCheckEmail()
    await title('Check your email')

    await ask('mine')
    expect(heard).toEqual([{ type: 'here', tabId: 'mine' }])
    expect(goTo).toHaveBeenCalledExactlyOnceWith(
      `${window.location.origin}${STEP}?client_id=web&tab_id=mine`,
    )
  })

  it('takes no notice of another sign-up', async () => {
    openOtherTab()
    showCheckEmail()
    await title('Check your email')

    await ask('theirs')
    expect(heard).toEqual([])
    expect(goTo).not.toHaveBeenCalled()
  })

  it('shows the step Keycloak is on now when it is loaded again', async () => {
    at(`${STEP}?execution=VERIFY_EMAIL&client_id=web&tab_id=mine`)
    showCheckEmail()

    await title('Check your email')
    expect(window.location.search).toBe('?client_id=web&tab_id=mine')
  })

  it('asks for the password without asking the other tab, and still answers it', async () => {
    openOtherTab('mine')
    showCheckEmail().unmount()

    const { unmount } = showFirstPassword()
    await title('Choose a password')
    await pause(50)
    expect(heard).toEqual([])
    await ask('mine')
    expect(heard).toEqual([{ type: 'here', tabId: 'mine' }])
    expect(goTo).not.toHaveBeenCalled()
    unmount()

    // Loaded again
    showFirstPassword()
    await title('Choose a password')
  })

  it('says what the link is for', async () => {
    showCheckEmail()

    await title('Check your email')
    expect(
      screen.getByText(/Open it to confirm your email, then carry on here\./),
    ).toBeVisible()
  })
})
