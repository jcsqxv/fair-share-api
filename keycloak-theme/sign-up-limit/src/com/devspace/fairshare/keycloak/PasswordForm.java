package com.devspace.fairshare.keycloak;

import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.authenticators.browser.UsernamePasswordForm;
import org.keycloak.authentication.authenticators.browser.UsernamePasswordFormFactory;
import org.keycloak.forms.login.LoginFormsProvider;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.UserModel;
import org.keycloak.models.credential.PasswordCredentialModel;
import org.keycloak.models.utils.FormMessage;

/**
 * Keycloak's own sign-in form, which tells the page more about someone who is signed in and has to confirm that it's
 * them. It takes the place of the original as {@link LimitedRegistration} does.
 */
public class PasswordForm extends UsernamePasswordForm {
    /** What the page has to say first: that a link was sent, or that it took too long. */
    private FormMessage success;
    private FormMessage error;

    private PasswordForm(KeycloakSession session) {
        super(session);
    }

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        success = context.getForwardedSuccessMessage();
        error = context.getForwardedErrorMessage();
        super.authenticate(context);
    }

    @Override
    protected Response challenge(AuthenticationFlowContext context, MultivaluedMap<String, String> formData) {
        tellThePage(context);
        return super.challenge(context, formData);
    }

    @Override
    protected Response challenge(AuthenticationFlowContext context, String error, String field) {
        tellThePage(context);
        return super.challenge(context, error, field);
    }

    /** Only about someone who is known already, never about an email that was just typed. */
    private void tellThePage(AuthenticationFlowContext context) {
        UserModel user = context.getUser();
        if (user == null || !isUserAlreadySetBeforeUsernamePasswordAuth(context)) return;
        LoginFormsProvider form = context.form();
        // Keycloak says so itself, but not while the account is locked after too many tries
        form.setAttribute(LoginFormsProvider.USERNAME_HIDDEN, true);
        form.setAttribute(LoginFormsProvider.REGISTRATION_DISABLED, true);
        // Someone who signs in with Google
        if (!user.credentialManager().isConfiguredFor(PasswordCredentialModel.TYPE))
            form.setAttribute("hasNoPassword", true);
        // Keycloak puts its request to confirm in the place of either message
        if (error != null) form.setError(error.getMessage(), error.getParameters());
        else if (success != null) form.setSuccess(success.getMessage(), success.getParameters());
    }

    public static class Factory extends UsernamePasswordFormFactory {
        @Override
        public Authenticator create(KeycloakSession session) {
            return new PasswordForm(session);
        }

        @Override
        public int order() {
            return 1;
        }
    }
}
