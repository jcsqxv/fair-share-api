package com.devspace.fairshare.keycloak;

import jakarta.ws.rs.core.MultivaluedMap;
import java.util.Optional;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.broker.IdpUsernamePasswordForm;
import org.keycloak.authentication.authenticators.broker.IdpUsernamePasswordFormFactory;
import org.keycloak.forms.login.LoginFormsProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;

/**
 * Keycloak's own step that joins a new way to sign in, such as Google, to an account that has the same email, once its
 * password is right. The page can ask for a link by email instead: {@link LinkByEmail} takes over then.
 */
public class LinkByPassword extends IdpUsernamePasswordForm {
    private LinkByPassword(KeycloakSession session) {
        super(session);
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        if (context.getHttpRequest().getDecodedFormParameters().containsKey("byEmail")) LinkByEmail.choose(context, true);
        else super.action(context);
    }

    @Override
    protected LoginFormsProvider setupForm(
            AuthenticationFlowContext context, MultivaluedMap<String, String> formData, Optional<UserModel> account) {
        LoginFormsProvider form = super.setupForm(context, formData, account);
        // Tells this page apart from the one for signing in, which has the same name
        account.ifPresent(user -> form.setAttribute("joinsAccount", user.getEmail()));
        return form;
    }

    public static class Factory extends IdpUsernamePasswordFormFactory {
        @Override
        public Authenticator create(KeycloakSession session) {
            return new LinkByPassword(session);
        }

        @Override
        public int order() {
            return 1;
        }
    }
}
