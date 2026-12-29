import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import {
  fieldErrors,
  getKcContextMock,
  registerContext,
  showPage,
} from '../test/showPage'
import type { PageContext } from './KcContext'

const title = (name: string) => screen.findByRole('heading', { level: 1, name })

type Message = NonNullable<PageContext<'login.ftl'>['message']>
const message = (type: Message['type'], summary: string) => ({ type, summary })

describe('sign in', () => {
  const login = (overrides = {}) =>
    getKcContextMock({
      pageId: 'login.ftl',
      overrides: {
        realm: { rememberMe: true, resetPasswordAllowed: true },
        ...overrides,
      },
    })

  it('asks for the email and the password', async () => {
    const context = login()
    showPage(context)

    await title('Sign in')
    await waitFor(() => expect(document.title).toBe('Sign in · FairShare'))
    const email = screen.getByLabelText('Email')
    expect(email).toHaveAttribute('name', 'username')
    expect(email).toHaveAttribute('autocomplete', 'username')
    expect(email).toHaveFocus()
    expect(screen.getByLabelText('Password')).toHaveAttribute(
      'autocomplete',
      'current-password',
    )
    expect(screen.getByLabelText('Keep me signed in')).not.toBeChecked()
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled()
    expect(
      screen.getByRole('link', { name: 'Forgot your password?' }),
    ).toHaveAttribute('href', context.url.loginResetCredentialsUrl)
    expect(
      screen.getByRole('link', { name: 'Create an account' }),
    ).toHaveAttribute('href', context.url.registrationUrl)
  })

  it('leaves out what the realm has turned off', async () => {
    showPage(
      login({
        realm: {
          rememberMe: false,
          resetPasswordAllowed: false,
          registrationAllowed: false,
        },
      }),
    )

    await title('Sign in')
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
    expect(screen.queryByRole('link')).not.toBeInTheDocument()
  })

  it('shows and hides the password', async () => {
    showPage(login())
    await title('Sign in')
    const password = screen.getByLabelText('Password')
    const button = screen.getByRole('button', { name: 'Show password' })

    await userEvent.type(password, 'a few words')
    await userEvent.click(button)
    expect(password).toHaveAttribute('type', 'text')
    expect(password).toHaveValue('a few words')
    // Typing goes on where it was
    expect(password).toHaveFocus()

    await userEvent.click(screen.getByRole('button', { name: 'Hide password' }))
    expect(password).toHaveAttribute('type', 'password')
    expect(password).toHaveValue('a few words')
  })

  it('keeps the focus on the button for someone on a keyboard', async () => {
    showPage(login())
    await title('Sign in')
    const button = screen.getByRole('button', { name: 'Show password' })
    button.focus()

    await userEvent.keyboard('{Enter}')
    expect(button).toHaveAccessibleName('Hide password')
    expect(button).toHaveFocus()
  })

  it('sends a shown password as a password, for password managers', async () => {
    showPage(login())
    await title('Sign in')
    const password = screen.getByLabelText('Password')
    await userEvent.type(screen.getByLabelText('Email'), 'ama@example.com')
    await userEvent.type(password, 'a few words')
    await userEvent.click(screen.getByRole('button', { name: 'Show password' }))

    fireEvent.submit(password.closest('form')!)
    expect(password).toHaveAttribute('type', 'password')
  })

  it('says a wrong password in plain words', async () => {
    showPage(
      login({
        messagesPerField: fieldErrors({
          username: 'That email or password isn’t right.',
        }),
      }),
    )

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(
      /^That email or password isn’t right\. After several tries, wait a few minutes\.$/,
    )
    expect(screen.getByLabelText('Email')).toBeInvalid()
  })

  it('gives no advice about the password for another error', async () => {
    showPage(
      login({
        messagesPerField: fieldErrors({ username: 'This account is off.' }),
      }),
    )

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('This account is off.')
    expect(alert).not.toHaveTextContent('After several tries')
  })

  it('says a reset link is on its way without saying the account exists', async () => {
    showPage(
      login({
        message: message(
          'success',
          'If there’s an account with that address, a link to set a new password is on its way.',
        ),
      }),
    )

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent('Check your email')
    expect(status).toHaveTextContent('If there’s an account')
    expect(status).toHaveClass('is-waiting')
  })

  it('offers the other ways to sign in that the realm has', async () => {
    showPage(
      login({
        social: {
          displayInfo: true,
          providers: [
            {
              loginUrl: '/google',
              alias: 'google',
              providerId: 'google',
              displayName: 'Google',
            },
          ],
        },
      }),
    )

    expect(
      await screen.findByRole('link', { name: 'Continue with Google' }),
    ).toHaveAttribute('href', '/google')
  })
})

describe('confirm it’s you', () => {
  const google = {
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
  const confirm = (overrides = {}) =>
    getKcContextMock({
      pageId: 'login.ftl',
      overrides: {
        usernameHidden: true,
        registrationDisabled: true,
        auth: { attemptedUsername: 'ama@example.com' },
        realm: { rememberMe: true, resetPasswordAllowed: true },
        message: message('info', 'Please re-authenticate to continue'),
        ...overrides,
      },
    })
  const lead = () =>
    screen.getByRole('heading', { level: 1 }).nextElementSibling

  it('asks only for the password, and says whose', async () => {
    const context = confirm()
    showPage(context)

    await title('Confirm it’s you')
    expect(lead()).toHaveTextContent(
      /^Enter the password for ama@example.com to go on\.$/,
    )
    expect(screen.getByLabelText('Password')).toHaveFocus()
    expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
    expect(document.body).not.toHaveTextContent('re-authenticate')
    expect(screen.getByRole('button', { name: 'Continue' })).toBeEnabled()
    expect(screen.getAllByRole('link')).toHaveLength(1)
    expect(
      screen.getByRole('link', { name: 'Forgot your password?' }),
    ).toHaveAttribute('href', context.url.loginResetCredentialsUrl)
  })

  it('cancels with a form of its own, which Keycloak answers', async () => {
    const context = confirm()
    showPage(context)

    const cancel = await screen.findByRole('button', { name: 'Cancel' })
    expect(cancel).toHaveAttribute('name', 'cancel')
    const form = cancel.closest('form')!
    expect(form).toHaveAttribute('action', context.url.loginAction)
    expect(form).not.toContainElement(screen.getByLabelText('Password'))
  })

  it('says that the password is wrong, not the email', async () => {
    showPage(
      confirm({
        message: undefined,
        messagesPerField: fieldErrors({
          password: 'That email or password isn’t right.',
        }),
      }),
    )

    expect(await screen.findByRole('alert')).toHaveTextContent(
      /^That password isn’t right\.After several tries, wait a few minutes\.$/,
    )
    expect(screen.getByLabelText('Password')).toBeInvalid()
  })

  it('says what happened when it took too long', async () => {
    showPage(
      confirm({
        message: message('error', 'That took too long. Sign in again.'),
      }),
    )

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'That took too long. Nothing has changed yet.',
    )
  })

  it('says that a link for a new password was sent', async () => {
    showPage(
      confirm({
        message: message(
          'success',
          'If there’s an account with that address, a link to set a new password is on its way.',
        ),
      }),
    )

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent('Check your email')
    expect(status).toHaveTextContent(
      'A link to set a new password is on its way.',
    )
    expect(status).not.toHaveTextContent('If there’s an account')
  })

  it('leads someone without a password to Google', async () => {
    showPage(confirm({ hasNoPassword: true, social: google }))

    await title('Confirm it’s you')
    expect(lead()).toHaveTextContent(
      'ama@example.com signs in with Google. Continue there to go on.',
    )
    expect(screen.queryByLabelText('Password')).not.toBeInTheDocument()
    expect(
      screen.getByRole('link', { name: 'Continue with Google' }),
    ).toHaveAttribute('href', '/google')
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeEnabled()
  })

  it('offers both to someone who has both', async () => {
    showPage(confirm({ social: google }))

    await title('Confirm it’s you')
    expect(lead()).toHaveTextContent(
      'Enter the password for ama@example.com to go on, or continue with Google.',
    )
    expect(screen.getByLabelText('Password')).toBeVisible()
    expect(
      screen.getByRole('link', { name: 'Continue with Google' }),
    ).toBeVisible()
  })
})

describe('create an account', () => {
  it('asks for one name and the email, and no password', async () => {
    const context = registerContext()
    showPage(context)

    await title('Create your account')
    const name = screen.getByLabelText('Your name')
    expect(name).toHaveAttribute('name', 'firstName')
    expect(name).toHaveAttribute('autocomplete', 'name')
    expect(name).toHaveAccessibleDescription('What people in your groups see')
    expect(screen.getByLabelText('Email')).toHaveAttribute('type', 'email')
    expect(screen.getAllByRole('textbox')).toHaveLength(2)
    expect(document.querySelector('[type=password]')).toBeNull()
    expect(
      screen.getByText(/link to confirm your email\. Then you choose/),
    ).toBeVisible()
    expect(screen.getByRole('button', { name: 'Create account' })).toBeEnabled()
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute(
      'href',
      context.url.loginUrl,
    )
  })

  it('keeps what was typed and ties the error to its field', async () => {
    const context = registerContext({
      firstName: 'Ama Owusu',
      email: 'ama@example.com',
    })
    const error = 'There’s already an account with this email. Sign in instead.'
    Object.assign(context.messagesPerField, fieldErrors({ email: error }))
    showPage(context)

    await title('Create your account')
    expect(screen.getByLabelText('Your name')).toHaveValue('Ama Owusu')
    const email = screen.getByLabelText('Email')
    expect(email).toHaveValue('ama@example.com')
    expect(email).toBeInvalid()
    expect(email).toHaveAccessibleDescription(error)
    expect(email).toHaveFocus()
  })

  it('links to the terms and the privacy policy of the app, in a new tab', async () => {
    showPage(registerContext())

    await title('Create your account')
    const terms = screen.getByRole('link', { name: 'terms' })
    expect(terms.closest('p')).toHaveTextContent(
      'By creating an account, you agree to the terms. The privacy policy says what we do with your data.',
    )
    const privacy = screen.getByRole('link', { name: 'privacy policy' })
    expect(terms).toHaveAttribute('href', 'https://app.example.com/terms')
    expect(privacy).toHaveAttribute('href', 'https://app.example.com/privacy')
    for (const link of [terms, privacy])
      expect(link).toHaveAttribute('target', '_blank')
  })

  it('keeps what was typed when there were too many sign-ups', async () => {
    const context = registerContext({
      firstName: 'Ama Owusu',
      email: 'ama@example.com',
    })
    const error =
      'Too many accounts were created from your network. Try again in an hour.'
    Object.assign(context.messagesPerField, fieldErrors({ global: error }))
    showPage(context)

    expect(await screen.findByRole('alert')).toHaveTextContent(error)
    expect(screen.getByLabelText('Your name')).toHaveValue('Ama Owusu')
    expect(screen.getByLabelText('Email')).toHaveValue('ama@example.com')
  })

  it('still asks for everything a realm set up differently wants', async () => {
    showPage(getKcContextMock({ pageId: 'register.ftl' }))

    await title('Create your account')
    await screen.findByLabelText(/Last name/)
    expect(document.querySelector('[type=password]')).not.toBeNull()
  })
})

describe('check your email', () => {
  it('names the address and offers to send the link again', async () => {
    const context = getKcContextMock({
      pageId: 'login-verify-email.ftl',
      overrides: { user: { email: 'ama@example.com' } },
    })
    showPage(context)

    await title('Check your email')
    expect(screen.getByText('ama@example.com')).toBeVisible()
    expect(screen.getByRole('link', { name: 'send it again' })).toHaveAttribute(
      'href',
      context.url.loginAction,
    )
    expect(screen.getByRole('link', { name: 'Start again' })).toHaveAttribute(
      'href',
      context.url.loginRestartFlowUrl,
    )
  })
})

describe('asking for the email again too soon', () => {
  const wait = (time: string) =>
    `We’ve just sent you a link. You can ask for another in ${time}.`

  it.each([
    [120, '2 minutes'],
    [61, '2 minutes'],
    [60, '60 seconds'],
    [45, '45 seconds'],
  ])('says how long to wait (%i seconds left)', async (seconds, time) => {
    showPage(
      getKcContextMock({
        pageId: 'login-verify-email.ftl',
        overrides: { message: message('error', wait(`${seconds} seconds`)) },
      }),
    )

    expect(await screen.findByRole('alert')).toHaveTextContent(wait(time))
  })

  it('leaves another error as it is', async () => {
    const error = 'We couldn’t send the email.'
    showPage(
      getKcContextMock({
        pageId: 'login-verify-email.ftl',
        overrides: { message: message('error', error) },
      }),
    )

    expect(await screen.findByRole('alert')).toHaveTextContent(error)
  })
})

describe('after opening the link in another tab', () => {
  it('goes to the step Keycloak is on now, not back to this one', async () => {
    window.history.replaceState(
      null,
      '',
      '/realms/x/login-actions/required-action?execution=VERIFY_EMAIL&client_id=web&tab_id=1',
    )
    showPage(getKcContextMock({ pageId: 'login-verify-email.ftl' }))

    const link = await screen.findByRole('link', {
      name: 'I’ve opened the link',
    })
    expect(new URL((link as HTMLAnchorElement).href)).toMatchObject({
      pathname: '/realms/x/login-actions/required-action',
      search: '?client_id=web&tab_id=1',
    })
  })
})

describe('forgot your password', () => {
  it('asks for the email', async () => {
    const context = getKcContextMock({ pageId: 'login-reset-password.ftl' })
    showPage(context)

    await title('Set a new password')
    expect(screen.getByLabelText('Email')).toHaveAttribute('name', 'username')
    expect(screen.getByRole('button', { name: 'Send me a link' })).toBeEnabled()
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute(
      'href',
      context.url.loginUrl,
    )
  })

  it('ties an error to the field', async () => {
    showPage(
      getKcContextMock({
        pageId: 'login-reset-password.ftl',
        overrides: {
          messagesPerField: fieldErrors({ username: 'Enter your email.' }),
        },
      }),
    )

    await title('Set a new password')
    expect(screen.getByLabelText('Email')).toHaveAccessibleDescription(
      'Enter your email.',
    )
  })
})

describe('delete the sign-in', () => {
  const confirm = (overrides = {}) =>
    getKcContextMock({
      pageId: 'delete-account-confirm.ftl',
      overrides: { triggered_from_aia: true, ...overrides },
    })

  it('says what goes, and offers to keep it', async () => {
    const context = confirm()
    showPage(context)

    await title('Delete your sign-in')
    expect(
      screen.getByText(
        'Your FairShare account is deleted. This removes your email and password as well. It can’t be undone.',
      ),
    ).toBeVisible()
    const remove = screen.getByRole('button', { name: 'Delete my sign-in' })
    expect(remove).not.toHaveAttribute('name')
    expect(remove.closest('form')).toHaveAttribute(
      'action',
      context.url.loginAction,
    )
    const keep = screen.getByRole('button', { name: 'Keep it' })
    expect(keep).toHaveAttribute('name', 'cancel-aia')
  })

  it('says when it didn’t work', async () => {
    const error = 'We couldn’t delete your sign-in. Try again.'
    showPage(confirm({ message: message('error', error) }))

    expect(await screen.findByRole('alert')).toHaveTextContent(error)
  })
})

describe('choose a password', () => {
  const first = 'Choose a password to finish your account.'
  const reset = 'Choose a new password.'
  const update = (overrides = {}) =>
    getKcContextMock({
      pageId: 'login-update-password.ftl',
      overrides: {
        passwordPolicies: { length: 15, maxLength: 128, notEmail: true },
        ...overrides,
      },
    })

  it('is the last step for a new person', async () => {
    showPage(update({ message: message('warning', first) }))

    await title('Choose a password')
    expect(screen.getByText(/Your email is confirmed/)).toBeVisible()
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription(
      'At least 15 characters. Let your password manager make one, or use 4 random words.',
    )
    expect(screen.getByLabelText('Password again')).toBeRequired()
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Finish' })).toBeEnabled()
    // The page says it itself, so Keycloak's sentence isn't shown as well.
    expect(screen.queryByText(first)).not.toBeInTheDocument()
  })

  const advice = 'Let your password manager make one, or use 4 random words.'

  it.each([
    [{ length: 12 }, `At least 12 characters. ${advice}`],
    [{ maxLength: 64, notEmail: true }, advice],
    [{}, advice],
  ])('takes the length from the realm (%o)', async (policies, help) => {
    const context = update({ message: message('warning', first) })
    context.passwordPolicies = policies
    showPage(context)

    await title('Choose a password')
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription(help)
  })

  it.each([first, reset])(
    'names the account for the person and a password manager (%s)',
    async (sent) => {
      showPage(
        update({
          message: message('warning', sent),
          username: 'ama@example.com',
        }),
      )

      const email = await screen.findByLabelText('Email')
      expect(email).toHaveValue('ama@example.com')
      expect(email).toHaveAttribute('readonly')
      expect(email).toHaveAttribute('autocomplete', 'username')
      // Keycloak reads a username or an email by these names.
      expect(email).toHaveAttribute('name', 'account-email')
      expect(
        email.compareDocumentPosition(
          screen.getByLabelText(/^(New password|Password)$/),
        ),
      ).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    },
  )

  it.each(['dev', undefined])(
    'leaves the line out without an email (%s)',
    async (username) => {
      showPage(update({ message: message('warning', first), username }))

      await title('Choose a password')
      expect(screen.queryByLabelText('Email')).not.toBeInTheDocument()
    },
  )

  it.each([
    'Use at least 15 characters.',
    'This password is too common. Choose another one.',
    'Your password can’t be your email. Choose another one.',
  ])('says under the field why it was refused (%s)', async (reason) => {
    showPage(
      update({
        // Keycloak ties these to no field
        message: message('error', reason),
        messagesPerField: fieldErrors({}),
      }),
    )

    const password = await screen.findByLabelText(/^(New password|Password)$/)
    expect(password).toBeInvalid()
    expect(password.closest('.field')).toHaveTextContent(reason)
    expect(screen.getAllByText(reason)).toHaveLength(1)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('shows only under the second field that the two differ', async () => {
    const reason = 'The two passwords aren’t the same.'
    showPage(
      update({
        message: message('error', reason),
        messagesPerField: fieldErrors({ 'password-confirm': reason }),
      }),
    )

    expect(await screen.findByLabelText(/again$/)).toBeInvalid()
    expect(screen.getAllByText(reason)).toHaveLength(1)
  })

  it('offers to sign out elsewhere after a forgotten password', async () => {
    showPage(update({ message: message('warning', reset) }))

    await title('Choose a new password')
    expect(screen.getByLabelText('New password')).toHaveAttribute(
      'autocomplete',
      'new-password',
    )
    expect(screen.getByLabelText('New password again')).toBeRequired()
    const everywhere = screen.getByLabelText('Sign out everywhere else')
    expect(everywhere).toBeChecked()
    expect(everywhere).toHaveAttribute('name', 'logout-sessions')
    expect(screen.getByRole('button', { name: 'Save password' })).toBeEnabled()
  })

  it.each([
    [first, 'Choose a password'],
    [reset, 'Choose a new password'],
  ])(
    'is still the same page after a failed attempt (%s)',
    async (sent, name) => {
      showPage(update({ message: message('warning', sent) })).unmount()

      showPage(
        update({
          message: message('error', 'Use at least 15 characters.'),
          messagesPerField: fieldErrors({
            password: 'Use at least 15 characters.',
          }),
        }),
      )

      await title(name)
      expect(
        screen.getByLabelText(/^(New password|Password)$/),
      ).toHaveAccessibleDescription(/Use at least 15 characters\./)
    },
  )

  it('can be cancelled when the person asked for it themselves', async () => {
    showPage(update({ isAppInitiatedAction: true }))

    await title('Choose a new password')
    const cancel = screen.getByRole('button', { name: 'Cancel' })
    expect(cancel).toHaveAttribute('name', 'cancel-aia')
    expect(cancel).toHaveAttribute('formnovalidate')
  })
})

describe('change your email', () => {
  const change = ({
    asked = 'ama@example.com',
    pending,
    error,
    ...overrides
  }: Record<string, unknown> & {
    asked?: string
    pending?: string
    error?: string
  } = {}) => {
    const context = getKcContextMock({
      pageId: 'update-email.ftl',
      overrides: {
        // As Keycloak sends them: `email` turns into what was typed
        user: {
          email: asked,
          attributes: {
            email: 'ama@example.com',
            ...(pending && { 'kc.email.pending': pending }),
          },
        },
        messagesPerField: fieldErrors(error ? { email: error } : {}),
        ...overrides,
      },
    })
    context.profile.attributesByName = {
      email: { ...context.profile.attributesByName.email!, value: asked },
    }
    return context
  }
  const field = () => screen.getByLabelText('New email')
  const keep = () => screen.getByRole('button', { name: 'Keep my email' })

  it('says which email there is now, and asks for the new one', async () => {
    const context = change({
      isAppInitiatedAction: true,
      // Keycloak's own words, which don't fit someone who asked for this
      message: message('warning', 'You need to update your email address.'),
    })
    showPage(context)

    await title('Change your email')
    expect(screen.getByText('ama@example.com')).toBeVisible()
    expect(field()).toHaveValue('')
    expect(field()).toHaveAttribute('name', 'email')
    expect(field()).toHaveFocus()
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument()
    expect(screen.queryByText(/You need to update/)).not.toBeInTheDocument()
    expect(field().closest('form')).toHaveAttribute(
      'action',
      context.url.loginAction,
    )
    expect(
      screen.getByRole('button', { name: 'Send me the link' }),
    ).toBeEnabled()
    // Back to the app, whatever is in the field
    expect(keep()).toHaveAttribute('name', 'cancel-aia')
    expect(keep()).toHaveAttribute('formnovalidate')
  })

  it('shows when Keycloak leaves out errors there are none of', async () => {
    const context = change({ isAppInitiatedAction: true })
    context.messagesPerField.getFirstError = () =>
      undefined as unknown as string
    showPage(context)

    await title('Change your email')
    expect(field()).not.toHaveAttribute('aria-invalid')
  })

  it.each([
    'There’s already an account with this email. Sign in instead.<br>Username already exists.',
    'Username already exists.',
  ])('refuses an email that another account has (%s)', async (error) => {
    showPage(
      change({
        isAppInitiatedAction: true,
        asked: 'kofi@example.com',
        error,
        message: message('error', error),
      }),
    )

    await title('Change your email')
    expect(field()).toHaveValue('kofi@example.com')
    expect(screen.getByText('ama@example.com')).toBeVisible()
    expect(field()).toHaveAccessibleDescription(
      'Another account already uses this email. Enter another one.',
    )
    expect(screen.queryByText(/Sign in instead/)).not.toBeInTheDocument()
  })

  it('says when it is too soon for another link', async () => {
    const tooSoon =
      'We’ve just sent you a link. You can ask for another in 20 seconds.'
    showPage(
      change({
        isAppInitiatedAction: true,
        message: message('error', tooSoon),
      }),
    )

    expect(await screen.findByRole('alert')).toHaveTextContent(tooSoon)
  })

  it('has a way out while a link is waiting, where Keycloak has none', async () => {
    showPage(
      change({
        asked: 'ama.owusu@example.com',
        pending: 'ama.owusu@example.com',
        message: message('info', 'A verification email was sent.'),
      }),
    )

    await title('Check your email')
    expect(screen.getByText('ama.owusu@example.com')).toBeVisible()
    expect(field()).toHaveValue('ama.owusu@example.com')
    expect(screen.getByRole('button', { name: 'Send it again' })).toBeEnabled()
    expect(screen.getByRole('link', { name: 'Carry on' })).toBeVisible()
    // Sending the email they have cancels the change
    expect(new FormData(keep().closest('form')!).get('email')).toBe(
      'ama@example.com',
    )
    expect(keep()).not.toHaveAttribute('name')
  })

  it('still has it after a mistake while a link is waiting', async () => {
    showPage(
      change({
        asked: 'kofi@example.com',
        pending: 'ama.owusu@example.com',
        error: 'Username already exists.',
      }),
    )

    await title('Change your email')
    expect(field()).toHaveValue('kofi@example.com')
    expect(new FormData(keep().closest('form')!).get('email')).toBe(
      'ama@example.com',
    )
  })
})

describe('when something went wrong', () => {
  it('says that the email was taken before the link was opened', async () => {
    showPage(
      getKcContextMock({
        pageId: 'error.ftl',
        overrides: {
          message: {
            summary:
              'There’s already an account with this email. Sign in instead.',
          },
        },
      }),
    )

    await title('That didn’t work')
    expect(
      screen.getByText(/Another account uses this email now/),
    ).toBeVisible()
  })

  it.each([
    'That link has run out',
    'That link has run out. Sign in and we’ll send a new one.',
  ])('says a link has run out, with a way back (%s)', async (summary) => {
    showPage(
      getKcContextMock({
        pageId: 'error.ftl',
        overrides: {
          message: { summary },
          client: { baseUrl: 'http://localhost:3000/' },
        },
      }),
    )

    await title('That link has run out')
    expect(screen.getByText(/Links work once/)).toBeVisible()
    expect(
      screen.getByRole('link', { name: 'Back to sign in' }),
    ).toHaveAttribute('href', 'http://localhost:3000/')
  })

  it('gives Keycloak’s reason for any other error', async () => {
    showPage(
      getKcContextMock({
        pageId: 'error.ftl',
        overrides: { message: { summary: 'Cookies are off.' } },
      }),
    )

    await title('That didn’t work')
    expect(screen.getByText('Cookies are off.')).toBeVisible()
  })

  it('lets someone go on after waiting too long', async () => {
    const context = getKcContextMock({ pageId: 'login-page-expired.ftl' })
    showPage(context)

    await title('This page has run out')
    expect(screen.getByRole('link', { name: 'Start again' })).toHaveAttribute(
      'href',
      context.url.loginRestartFlowUrl,
    )
    expect(
      screen.getByRole('link', { name: 'carry on where you were' }),
    ).toHaveAttribute('href', context.url.loginAction)
  })
})

describe('a message with one thing to do next', () => {
  const info = (overrides = {}) =>
    getKcContextMock({
      pageId: 'info.ftl',
      overrides: {
        messageHeader: undefined,
        actionUri: undefined,
        client: { baseUrl: 'http://localhost:3000/' },
        ...overrides,
      },
    })

  it('leads back to FairShare', async () => {
    showPage(
      info({
        messageHeader: 'Email confirmed',
        message: message('info', 'You can sign in now.'),
      }),
    )

    await title('Email confirmed')
    expect(screen.getByText('You can sign in now.')).toBeVisible()
    expect(
      screen.getByRole('link', { name: 'Go to FairShare' }),
    ).toHaveAttribute('href', 'http://localhost:3000/')
  })

  it('says where the link to a new email went', async () => {
    showPage(
      info({
        messageHeader: 'Check your email',
        message: message('info', 'We sent a link to ama.owusu@example.com.'),
      }),
    )

    await title('Check your email')
    expect(screen.getByText('Nothing there? Look in spam.')).toBeVisible()
  })

  it('goes on with a step that Keycloak wants confirmed', async () => {
    showPage(
      info({
        message: message('info', 'Confirm your email'),
        actionUri: '/confirm',
      }),
    )

    // The message is the title, so it isn't repeated below it.
    await title('Confirm your email')
    expect(screen.getAllByText('Confirm your email')).toHaveLength(1)
    expect(screen.getByRole('link', { name: 'Continue' })).toHaveAttribute(
      'href',
      '/confirm',
    )
  })

  it('offers a password to someone who opens the link again without one', async () => {
    showPage(
      info({
        messageHeader: 'Email confirmed',
        message: message('info', 'You’ve already confirmed your email.'),
      }),
    )

    await title('Email confirmed')
    expect(screen.getByText(/No password yet\?/)).toBeVisible()
    // Without the sign-up that is over
    expect(
      screen.getByRole('link', { name: 'Choose a password' }),
    ).toHaveAttribute(
      'href',
      '/realms/x/login-actions/reset-credentials?client_id=web',
    )
  })

  it('doesn’t offer one when there is a password for sure', async () => {
    showPage(info({ message: message('success', 'Your email is confirmed.') }))

    await title('Your email is confirmed.')
    expect(screen.queryByText(/password/)).not.toBeInTheDocument()
  })

  it('has no link when Keycloak says so', async () => {
    showPage(info({ message: message('info', 'Done'), skipLink: true }))

    await title('Done')
    expect(screen.queryByRole('link')).not.toBeInTheDocument()
  })
})

describe('a page outside the design', () => {
  it('has the FairShare frame', async () => {
    showPage(getKcContextMock({ pageId: 'logout-confirm.ftl' }))

    const main = await screen.findByRole('main')
    expect(
      within(screen.getByRole('banner')).getByText('FairShare'),
    ).toBeVisible()
    expect(within(main).getByRole('heading', { level: 1 })).toBeVisible()
  })
})

describe('beside the form', () => {
  it.each([
    'login.ftl',
    'login-verify-email.ftl',
    'error.ftl',
    'logout-confirm.ftl',
  ] as const)(
    '%s has the four blocks, which are not read out',
    async (pageId) => {
      const { container } = showPage(getKcContextMock({ pageId }))
      await screen.findByRole('main')

      const blocks = container.querySelector('.blocks')
      expect(blocks).toHaveAttribute('aria-hidden', 'true')
      expect(blocks?.querySelectorAll('.block > svg')).toHaveLength(4)
    },
  )
})
