package com.devspace.fairshare.keycloak;

import jakarta.ws.rs.core.MultivaluedMap;
import java.time.InstantSource;
import java.util.List;
import org.keycloak.Config;
import org.keycloak.authentication.FormContext;
import org.keycloak.authentication.ValidationContext;
import org.keycloak.authentication.forms.RegistrationPage;
import org.keycloak.authentication.forms.RegistrationUserCreation;
import org.keycloak.events.Details;
import org.keycloak.models.AbstractKeycloakTransaction;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.utils.FormMessage;

/**
 * Keycloak's own step that creates an account, with a limit. It has the same id and a higher order, so Keycloak uses it
 * in the place of its own, and no realm has to change.
 */
public class LimitedRegistration extends RegistrationUserCreation {
    private static final String CREATED = LimitedRegistration.class.getName();

    private Limit limit;

    @Override
    public void init(Config.Scope config) {
        limit = new Limit(
                Setting.limit("SIGN_UPS_PER_HOUR", 20), Setting.limit("SIGN_UPS_PER_DAY", 200), InstantSource.system());
    }

    @Override
    public int order() {
        return 1;
    }

    @Override
    public void validate(ValidationContext context) {
        KeycloakSession session = context.getSession();
        String network = Visitor.network(session);
        Limit.Answer answer = limit.take(network);
        if (answer != Limit.Answer.TAKEN) {
            refuse(context, answer);
            return;
        }
        // Taken before the rest is checked, and given back unless an account was really saved
        session.getTransactionManager().enlistAfterCompletion(new AbstractKeycloakTransaction() {
            @Override
            protected void commitImpl() {
                if (session.getAttribute(CREATED) == null) limit.giveBack(network);
            }

            @Override
            protected void rollbackImpl() {
                limit.giveBack(network);
            }
        });
        super.validate(context);
    }

    @Override
    public void success(FormContext context) {
        super.success(context);
        context.getSession().setAttribute(CREATED, true);
    }

    private static void refuse(ValidationContext context, Limit.Answer answer) {
        MultivaluedMap<String, String> typed = context.getHttpRequest().getDecodedFormParameters();
        typed.remove(RegistrationPage.FIELD_PASSWORD);
        typed.remove(RegistrationPage.FIELD_PASSWORD_CONFIRM);
        context.getEvent().detail(Details.REGISTER_METHOD, "form");
        context.error("too_many_sign_ups");
        // The missing passwords would be an error as well
        context.excludeOtherErrors();
        context.validationError(typed, List.of(new FormMessage(
                answer == Limit.Answer.TOO_MANY_TODAY ? "tooManySignUpsToday" : "tooManySignUpsFromNetwork")));
    }
}
