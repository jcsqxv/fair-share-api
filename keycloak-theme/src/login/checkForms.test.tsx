import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import {
  fieldErrors,
  getKcContextMock,
  registerContext,
  showPage,
} from '../test/showPage'

// What the form would send, when nothing stops it.
const sent = vi.fn((event: Event) => event.preventDefault())

beforeEach(() => {
  sent.mockClear()
  window.addEventListener('submit', sent)
  return () => window.removeEventListener('submit', sent)
})

const signIn = () => showPage(getKcContextMock({ pageId: 'login.ftl' }))

const choosePassword = (overrides = {}) =>
  showPage(
    getKcContextMock({
      pageId: 'login-update-password.ftl',
      overrides: {
        passwordPolicies: { length: 15 },
        username: 'ama@example.com',
        ...overrides,
      },
    }),
  )

const press = async (name: string) =>
  userEvent.click(await screen.findByRole('button', { name }))

describe('before a form is sent', () => {
  it('says what each empty field needs and goes to the first', async () => {
    signIn()
    await press('Sign in')

    const email = screen.getByLabelText('Email')
    const password = screen.getByLabelText('Password')
    expect(email).toHaveAccessibleDescription('Enter your email.')
    expect(password).toHaveAccessibleDescription('Enter your password.')
    expect(email).toBeInvalid()
    expect(password).toBeInvalid()
    expect(email).toHaveFocus()
    expect(sent).not.toHaveBeenCalled()
    // Without this the browser shows its own pop-up instead.
    expect(email.closest('form')).toHaveAttribute('novalidate')
  })

  it('does the same after Enter', async () => {
    signIn()
    await userEvent.type(
      await screen.findByLabelText('Email'),
      'ama@example.com{Enter}',
    )

    expect(screen.getByLabelText('Password')).toHaveFocus()
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription(
      'Enter your password.',
    )
    expect(sent).not.toHaveBeenCalled()
  })

  it.each(['dev', 'ama@', '@example.com'])(
    'signs in with an email only (%s)',
    async (typed) => {
      signIn()
      await userEvent.type(await screen.findByLabelText('Email'), typed)
      await userEvent.type(screen.getByLabelText('Password'), 'anything')
      await press('Sign in')

      expect(screen.getByLabelText('Email')).toHaveAccessibleDescription(
        'That isn’t an email address.',
      )
      expect(sent).not.toHaveBeenCalled()
    },
  )

  it('leaves the rest of the email to Keycloak, and any password', async () => {
    signIn()
    await userEvent.type(await screen.findByLabelText('Email'), 'a@b')
    await userEvent.type(screen.getByLabelText('Password'), 'x')
    await press('Sign in')

    expect(sent).toHaveBeenCalledOnce()
  })

  it('counts a field filled without typing as filled', async () => {
    signIn()
    const email = await screen.findByLabelText<HTMLInputElement>('Email')
    email.value = 'ama@example.com'
    screen.getByLabelText<HTMLInputElement>('Password').value = 'saved'
    await press('Sign in')

    expect(sent).toHaveBeenCalledOnce()
  })

  it('takes the message away once the person types', async () => {
    signIn()
    await press('Sign in')
    await userEvent.type(screen.getByLabelText('Email'), 'a')

    expect(screen.getByLabelText('Email')).toBeValid()
    expect(screen.queryByText('Enter your email.')).not.toBeInTheDocument()
    expect(screen.getByText('Enter your password.')).toBeVisible()
  })

  it('asks for a name and an email', async () => {
    showPage(registerContext())
    await press('Create account')

    const name = screen.getByLabelText('Your name')
    expect(name).toHaveAccessibleDescription(
      'Enter your name. What people in your groups see',
    )
    expect(name).toHaveFocus()
    expect(screen.getByLabelText('Email')).toHaveAccessibleDescription(
      'Enter your email.',
    )
  })

  it('replaces what Keycloak said, and gives it back', async () => {
    const taken = 'There’s already an account with this email.'
    const context = registerContext({ firstName: 'Ama', email: 'ama@b.com' })
    Object.assign(context.messagesPerField, fieldErrors({ email: taken }))
    showPage(context)
    const email = await screen.findByLabelText('Email')

    await userEvent.clear(email)
    await press('Create account')
    expect(email).toHaveAccessibleDescription('Enter your email.')
    expect(screen.getByText(taken)).not.toBeVisible()

    await userEvent.type(email, 'a')
    expect(email).toHaveAccessibleDescription(taken)
    expect(screen.getByText(taken)).toBeVisible()
  })

  it('asks for the email to send a link to', async () => {
    showPage(getKcContextMock({ pageId: 'login-reset-password.ftl' }))
    await press('Send me a link')

    expect(screen.getByLabelText('Email')).toHaveAccessibleDescription(
      'Enter your email.',
    )
  })

  it.each([
    ['short one', 'That’s 9 characters. Use at least 15.'],
    ['x', 'That’s 1 character. Use at least 15.'],
    // Two for Keycloak as well, which counts the same way.
    ['🎈'.repeat(7), 'That’s 14 characters. Use at least 15.'],
    ['   ', 'Enter your password.'],
  ])('says how long a password is (%s)', async (typed, mistake) => {
    choosePassword()
    await userEvent.type(await screen.findByLabelText('Password'), typed)
    await userEvent.type(screen.getByLabelText('Password again'), typed)
    await press('Finish')

    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription(
      new RegExp(`^${mistake.replaceAll('.', '\\.')} At least 15`),
    )
    expect(sent).not.toHaveBeenCalled()
  })

  it('sends a password that is long enough', async () => {
    choosePassword()
    const long = '🎈'.repeat(8)
    await userEvent.type(await screen.findByLabelText('Password'), long)
    await userEvent.type(screen.getByLabelText('Password again'), long)
    await press('Finish')

    expect(sent).toHaveBeenCalledOnce()
  })

  it('checks a password that is being shown', async () => {
    choosePassword()
    await userEvent.type(await screen.findByLabelText('Password'), 'short')
    await userEvent.click(
      screen.getAllByRole('button', { name: 'Show password' })[0]!,
    )
    await press('Finish')

    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'text')
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription(
      /^That’s 5 characters\./,
    )
  })

  it('lets Cancel through with nothing filled in', async () => {
    choosePassword({ isAppInitiatedAction: true })
    await press('Cancel')

    expect(sent).toHaveBeenCalledOnce()
  })

  it('covers the pages that are Keycloak’s own', async () => {
    showPage(
      getKcContextMock({
        pageId: 'login.ftl',
        overrides: { enableWebAuthnConditionalUI: true },
      }),
    )
    await press('Sign In')

    expect(screen.getByText('Enter your password.')).toBeVisible()
    expect(sent).not.toHaveBeenCalled()
  })
})
