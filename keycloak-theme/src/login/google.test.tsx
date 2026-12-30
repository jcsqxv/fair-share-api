import { act, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'

import {
  fieldErrors,
  getKcContextMock,
  registerContext,
  showPage,
} from '../test/showPage'

const social = {
  displayInfo: true,
  providers: [
    {
      loginUrl: '/google',
      alias: 'google',
      providerId: 'google',
      displayName: 'Google',
    },
  ],
}
const title = (name: string) => screen.findByRole('heading', { level: 1, name })
const login = (overrides = {}) =>
  getKcContextMock({
    pageId: 'login.ftl',
    overrides: { social, ...overrides },
  })
const wrongPassword = fieldErrors({
  password: 'That email or password isn’t right.',
})

beforeEach(() => window.history.replaceState(null, ''))

describe('the ways to sign in', () => {
  it('shows only Google and the email at first', async () => {
    showPage(login())

    await title('Sign in')
    expect(
      screen.getByRole('link', { name: 'Continue with Google' }),
    ).toHaveAttribute('href', '/google')
    expect(
      screen.getByRole('button', { name: 'Continue with email' }),
    ).toBeEnabled()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'terms' })).toHaveAttribute(
      'href',
      'https://app.example.com/terms',
    )
  })

  it('opens the form for the email, and goes back', async () => {
    const user = userEvent.setup()
    showPage(login())

    await user.click(
      await screen.findByRole('button', { name: 'Continue with email' }),
    )
    await title('Sign in with email')
    expect(screen.getByLabelText('Email')).toHaveFocus()

    await user.click(
      screen.getByRole('button', { name: 'Other ways to sign in' }),
    )
    await title('Sign in')
    expect(
      screen.getByRole('button', { name: 'Continue with email' }),
    ).toHaveFocus()
  })

  it('follows the browser’s Back button', async () => {
    const user = userEvent.setup()
    showPage(login())
    await user.click(
      await screen.findByRole('button', { name: 'Continue with email' }),
    )
    await title('Sign in with email')

    act(() => window.history.back())

    await title('Sign in')
  })

  it('keeps the form open when the page is loaded again', async () => {
    window.history.replaceState({ isEmailForm: true }, '')
    showPage(login())

    await title('Sign in with email')
  })

  it('keeps the form open after a mistake', async () => {
    showPage(
      login({
        login: { username: 'ama@example.com' },
        messagesPerField: wrongPassword,
      }),
    )

    await title('Sign in with email')
    expect(screen.getByRole('alert')).toHaveTextContent('isn’t right')
  })

  it('says that they didn’t finish with Google', async () => {
    showPage(
      login({
        message: {
          type: 'error',
          summary: 'Access denied when authenticating with Google',
        },
      }),
    )

    await title('Sign in')
    const notice = screen.getByRole('status')
    expect(notice).toHaveTextContent('You didn’t finish with Google')
    expect(notice).toHaveClass('is-waiting')
  })
})

describe('the ways to create an account', () => {
  const register = () => ({ ...registerContext(), social })

  it('shows both ways and the terms at first', async () => {
    const user = userEvent.setup()
    showPage(register())

    await title('Create your account')
    expect(
      screen.getByRole('link', { name: 'Continue with Google' }),
    ).toBeVisible()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.getByText(/Either way, you agree to the/)).toBeVisible()

    await user.click(
      screen.getByRole('button', { name: 'Continue with email' }),
    )
    expect(screen.getByLabelText('Your name')).toHaveFocus()
    expect(
      screen.getByRole('button', { name: 'Other ways to sign up' }),
    ).toBeEnabled()
  })

  it('keeps the form open after a mistake', async () => {
    showPage({
      ...register(),
      messagesPerField: fieldErrors({ email: 'Enter your email.' }),
    })

    expect(await screen.findByLabelText('Email')).toBeInvalid()
  })
})

describe('joining Google to an account', () => {
  const join = (overrides = {}) =>
    login({
      joinsAccount: 'ama@example.com',
      login: { username: 'ama@example.com' },
      registrationDisabled: true,
      ...overrides,
    })

  it('asks for the password of that account', async () => {
    const context = join()
    showPage(context)

    await title('You already have an account')
    expect(screen.getByText('ama@example.com')).toBeVisible()
    expect(screen.getByLabelText('Password')).toHaveFocus()
    expect(document.querySelector('[name=username]')).toHaveValue(
      'ama@example.com',
    )
    expect(
      screen.queryByRole('link', { name: 'Continue with Google' }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cancel' })).toHaveAttribute(
      'href',
      context.url.loginRestartFlowUrl,
    )
  })

  it('asks for a link with a form of its own', async () => {
    showPage(join())

    const link = await screen.findByRole('button', {
      name: 'Email me a link instead',
    })
    expect(link).toHaveAttribute('name', 'byEmail')
    expect(link.closest('form')).not.toContainElement(
      screen.getByLabelText('Password'),
    )
  })

  it('says that the password is wrong, not the email', async () => {
    showPage(join({ messagesPerField: wrongPassword }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      /^That password isn’t right\./,
    )
  })

  const byEmail = (hasPassword: boolean) =>
    getKcContextMock({
      pageId: 'login-idp-link-email.ftl',
      overrides: { joinsAccount: 'ama@example.com', hasPassword },
    })

  it('waits for the link, and offers the password again', async () => {
    window.history.replaceState(null, '', '/?execution=1&tab_id=2')
    showPage(byEmail(true))

    await title('Check your email')
    expect(screen.getByText('ama@example.com')).toBeVisible()
    // Loading the page again must not send anything.
    await waitFor(() => expect(window.location.search).toBe('?tab_id=2'))
    expect(
      screen.getByRole('button', { name: 'send it again' }),
    ).not.toHaveAttribute('name', 'byPassword')
    expect(
      screen.getByRole('button', { name: 'Use your password instead' }),
    ).toHaveAttribute('name', 'byPassword')
  })

  it('offers no password to someone without one', async () => {
    showPage(byEmail(false))

    await title('Check your email')
    expect(screen.queryByText(/password/)).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Cancel' })).toBeVisible()
  })
})

describe('a name that Google left out', () => {
  const review = (email: string) => {
    const context = getKcContextMock({ pageId: 'idp-review-user-profile.ftl' })
    context.profile.attributesByName = registerContext({
      email,
    }).profile.attributesByName
    return context
  }

  it('asks for the name only, and sends the rest back', async () => {
    showPage(review('ama@example.com'))

    await title('What’s your name?')
    expect(screen.getByLabelText('Your name')).toHaveFocus()
    expect(screen.getAllByRole('textbox')).toHaveLength(1)
    expect(document.querySelector('[name=email]')).toHaveValue(
      'ama@example.com',
    )
  })

  it('leaves it to Keycloak when more is missing', async () => {
    showPage(review(''))

    await screen.findByRole('heading', { level: 1 })
    expect(screen.queryByText('What’s your name?')).not.toBeInTheDocument()
  })
})
