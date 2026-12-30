package com.devspace.fairshare.keycloak;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.broker.IdpEmailVerificationAuthenticator;
import org.keycloak.authentication.authenticators.broker.IdpEmailVerificationAuthenticatorFactory;
import org.keycloak.authentication.authenticators.broker.util.SerializedBrokeredIdentityContext;
import org.keycloak.broker.provider.BrokeredIdentityContext;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserManager;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.representations.IDToken;
import org.keycloak.sessions.AuthenticationSessionModel;

/**
 * Keycloak's own step that joins a new way to sign in to an account by a link in an email. Keycloak has it before the
 * password and sends the email at once. Here it waits until the person asks for it on the page of
 * {@link LinkByPassword}, unless the account has no password. A sign-up by email that nobody finished makes way.
 */
public class LinkByEmail extends IdpEmailVerificationAuthenticator {
    private static final Logger LOG = Logger.getLogger(LinkByEmail.class);

    private static final String ASKED_FOR = "FAIRSHARE_LINK_BY_EMAIL";

    /** Sent already, or opened already: kept, so that changing over and back sends no second email. */
    private static final List<String> KEPT = List.of(
            BROKERED_CONTEXT_NOTE,
            IDP_LINK_CONFIRMATION_EMAIL_KEY,
            VERIFY_ACCOUNT_IDP_USERNAME,
            VERIFY_ACCOUNT_IDP_CROSS_BROWSER);

    /**
     * Changes between the two ways. Keycloak would go back to the step it showed last, so the steps start again, with
     * the person that Google sent.
     */
    static void choose(AuthenticationFlowContext context, boolean byEmail) {
        AuthenticationSessionModel signIn = context.getAuthenticationSession();
        Map<String, String> kept = new HashMap<>();
        for (String note : KEPT) if (signIn.getAuthNote(note) != null) kept.put(note, signIn.getAuthNote(note));
        if (byEmail) kept.put(ASKED_FOR, "true");
        context.resetFlow(() -> kept.forEach(signIn::setAuthNote));
    }

    @Override
    protected void authenticateImpl(
            AuthenticationFlowContext context, SerializedBrokeredIdentityContext serialized, BrokeredIdentityContext broker) {
        AuthenticationSessionModel signIn = context.getAuthenticationSession();
        UserModel account = getExistingUser(context.getSession(), context.getRealm(), signIn);
        boolean hasPassword = account.credentialManager().isConfiguredFor(PasswordCredentialModel.TYPE);
        if (isUnfinished(context, account) && isEmailVerified(broker)) {
            // Deleted, not taken over: whoever began it may still have the page open, and would be signed in with it
            new UserManager(context.getSession()).removeUser(context.getRealm(), account);
            LOG.info("Deleted an unfinished sign-up, as its owner came with another way to sign in");
            choose(context, false);
            return;
        }
        boolean hasOpenedLink = signIn.getAuthNote(VERIFY_ACCOUNT_IDP_USERNAME) != null;
        if (hasPassword && !hasOpenedLink && signIn.getAuthNote(ASKED_FOR) == null) {
            context.attempted();
            return;
        }
        context.form().setAttribute("joinsAccount", account.getEmail()).setAttribute("hasPassword", hasPassword);
        super.authenticateImpl(context, serialized, broker);
    }

    /** Whether nobody ever got in: a sign-up that was left before a password was chosen. */
    private static boolean isUnfinished(AuthenticationFlowContext context, UserModel account) {
        boolean hasCredential =
                account.credentialManager().getStoredCredentialsStream().findAny().isPresent();
        return !hasCredential
                && context.getSession()
                        .users()
                        .getFederatedIdentitiesStream(context.getRealm(), account)
                        .findAny()
                        .isEmpty();
    }

    /** Whether the provider says that it checked the address. */
    private static boolean isEmailVerified(BrokeredIdentityContext broker) {
        return broker.getIdpConfig().isTrustEmail()
                && Boolean.TRUE.equals(broker.getContextData().get(IDToken.EMAIL_VERIFIED));
    }

    @Override
    protected void actionImpl(
            AuthenticationFlowContext context, SerializedBrokeredIdentityContext serialized, BrokeredIdentityContext broker) {
        if (context.getHttpRequest().getDecodedFormParameters().containsKey("byPassword")) choose(context, false);
        else super.actionImpl(context, serialized, broker);
    }

    public static class Factory extends IdpEmailVerificationAuthenticatorFactory {
        private static final LinkByEmail STEP = new LinkByEmail();

        @Override
        public Authenticator create(KeycloakSession session) {
            return STEP;
        }

        @Override
        public int order() {
            return 1;
        }
    }
}
