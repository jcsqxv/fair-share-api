import { i18nBuilder } from 'keycloakify/login'

import type { ThemeName } from '../kc.gen'

// Keycloak's own messages in FairShare's words. They go into the theme, so
// Keycloak sends them, and a page can tell from one why it is shown.
const { useI18n, ofTypeI18n } = i18nBuilder
  .withThemeName<ThemeName>()
  .withCustomTranslations({
    en: {
      registerTitle: 'Create your account',

      // The same for a locked account, so nobody learns which accounts exist
      invalidUserMessage: 'That email or password isn’t right.',
      accountTemporarilyDisabledMessage: 'That email or password isn’t right.',
      accountPermanentlyDisabledMessage: 'That email or password isn’t right.',
      missingUsernameMessage: 'Enter your email.',
      missingEmailMessage: 'Enter your email.',
      invalidEmailMessage: 'Enter an email address, such as ama@example.com.',
      'error-invalid-email': 'Enter an email address, such as ama@example.com.',
      'error-user-attribute-required': 'Fill this in.',
      emailExistsMessage:
        'There’s already an account with this email. Sign in instead.',
      // These three come from sign-up-limit
      tooManySignUpsFromNetwork:
        'Too many accounts were created from your network. Try again in an hour.',
      tooManySignUpsToday:
        'We can’t take new accounts right now. Try again tomorrow.',
      tooManyPasswordLinks:
        'Too many links were asked for from your network. Try again in an hour.',

      updatePasswordMessage: 'Choose a password to finish your account.',
      resetPasswordMessage: 'Choose a new password.',
      emailSentMessage:
        'If there’s an account with that address, a link to set a new password is on its way.',
      // {0} is the seconds left. The page says a long wait in minutes.
      emailVerifySendCooldown:
        'We’ve just sent you a link. You can ask for another in {0} seconds.',
      missingPasswordMessage: 'Enter a password.',
      notMatchPasswordMessage: 'The two passwords aren’t the same.',
      invalidPasswordMinLengthMessage: 'Use at least {0} characters.',
      invalidPasswordMaxLengthMessage: 'Use at most {0} characters.',
      invalidPasswordBlacklistedMessage:
        'This password is too common. Choose another one.',
      invalidPasswordNotEmailMessage:
        'Your password can’t be your email. Choose another one.',

      confirmEmailAddressVerificationHeader: 'Confirm your email',
      // Only seen in another browser than the one of the sign-up. Someone who
      // has a password sees it too.
      confirmEmailAddressVerification:
        'Is {0} your email address? If you’re signing up, you choose a password next. That’s the last step.',
      emailVerifiedMessageHeader: 'Email confirmed',
      emailVerifiedAlreadyMessageHeader: 'Email confirmed',
      emailVerifiedMessage: 'Your email is confirmed.',
      emailVerifiedAlreadyMessage: 'You’ve already confirmed your email.',

      emailUpdateConfirmationSentTitle: 'Check your email',
      emailUpdateConfirmationSent:
        'We sent a link to {0}. Your email changes once you open it, and nothing changes until then.',
      emailUpdatedTitle: 'Your email is changed',
      emailUpdated: 'From now on, you sign in with {0}.',
      // The link was opened before
      staleEmailVerificationLink:
        'This link doesn’t work any more. You may have opened it already.',
      // The person kept their email, or asked for a link to another address
      emailVerificationCancelled:
        'This link doesn’t work any more. You kept your email, or asked for a newer link.',

      expiredActionTokenNoSessionMessage: 'That link has run out',
      expiredActionTokenSessionExistsMessage:
        'That link has run out. Sign in and we’ll send a new one.',
      expiredActionMessage:
        'That link has run out. Sign in and we’ll send a new one.',
      expiredCodeMessage: 'That took too long. Sign in again.',
      // Mostly seen when someone finished on another device
      cookieNotFoundMessage:
        'This page is no longer in use. Sign in again. If that doesn’t help, allow cookies for this site.',

      // About Google. The link is confirmed in another browser than it began in,
      // and only there these show.
      identityProviderUnexpectedErrorMessage:
        'Google isn’t answering. Try again in a moment, or use your email.',
      identityProviderAuthenticationFailedMessage:
        'Google isn’t answering. Try again in a moment, or use your email.',
      confirmAccountLinking: 'Add Google to your account?',
      confirmAccountLinkingBody:
        'You can then sign in with the Google account {0}. Only go on if you asked for this yourself.',
      identityProviderLinkSuccessHeader: 'That’s confirmed',
      identityProviderLinkSuccess:
        'Go back to the page where you started, and press “I’ve opened the link” there.',
      identityProviderLinkConfirmedAlreadyMessageHeader:
        'You’ve opened this link already',
      identityProviderLinkConfirmedAlreadyMessage:
        'Carry on where you started, or sign in again.',

      userDeletedSuccessfully: 'Your sign-in is deleted',
      errorDeletingAccount: 'We couldn’t delete your sign-in. Try again.',
      deletingAccountForbidden: 'Your sign-in can’t be deleted here.',

      accountUpdatedTitle: 'You’re all set',
      accountUpdatedMessage: 'Your account is ready. You can sign in now.',
    },
  })
  .build()

export type I18n = typeof ofTypeI18n
export { useI18n }
