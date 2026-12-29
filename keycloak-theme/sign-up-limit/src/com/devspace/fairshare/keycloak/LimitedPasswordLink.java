package com.devspace.fairshare.keycloak;

import java.time.InstantSource;
import org.keycloak.Config;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.authenticators.browser.AbstractUsernameFormAuthenticator;
import org.keycloak.authentication.authenticators.resetcred.ResetCredentialChooseUser;

/**
 * Keycloak's own step that takes the email for a password link, with a limit, in the same way as
 * {@link LimitedRegistration}. It counts before looking for an account, so the answer doesn't tell whether there is one.
 */
public class LimitedPasswordLink extends ResetCredentialChooseUser {
    private Limit limit;

    @Override
    public void init(Config.Scope config) {
        // No limit for the whole day: a few people could use it up, and nobody else could set a new password
        limit = new Limit(Setting.limit("PASSWORD_LINKS_PER_HOUR", 20), 0, InstantSource.system());
    }

    @Override
    public int order() {
        return 1;
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        String username = context.getHttpRequest().getDecodedFormParameters().getFirst("username");
        // Keycloak refuses these itself, without an email
        boolean isRefusedAnyway = username == null || username.isBlank() || username.length() > 255;
        if (isRefusedAnyway || limit.take(Visitor.network(context.getSession())) == Limit.Answer.TAKEN) {
            super.action(context);
            return;
        }
        context.getEvent().error("too_many_password_links");
        // The form shows it again
        context.getAuthenticationSession()
                .setAuthNote(AbstractUsernameFormAuthenticator.ATTEMPTED_USERNAME, username.strip());
        context.challenge(context.form().setError("tooManyPasswordLinks").createPasswordReset());
    }
}
