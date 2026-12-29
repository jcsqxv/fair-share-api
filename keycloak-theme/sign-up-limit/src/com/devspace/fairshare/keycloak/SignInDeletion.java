package com.devspace.fairshare.keycloak;

import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.core.Response;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jboss.logging.Logger;
import org.keycloak.common.util.Time;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionTask;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserManager;
import org.keycloak.models.UserModel;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.representations.AccessToken;
import org.keycloak.services.Urls;
import org.keycloak.services.managers.AppAuthManager;
import org.keycloak.services.managers.AuthenticationManager.AuthResult;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.util.TokenUtil;

/**
 * Deletes the sign-in of the person whose token this is: the user, their sessions and their links to other providers.
 * The API calls it with the token of someone whose account it has just deleted. The request names nobody, so nobody
 * else's can be deleted, and no browser app may call it, as it answers without CORS headers.
 */
public class SignInDeletion implements RealmResourceProvider {
    /** The app's client, and the API's name in the audience of its tokens. */
    private static final String CLIENT = "fairshare-api";

    private static final Logger LOG = Logger.getLogger(SignInDeletion.class);

    private final KeycloakSession session;
    private final int maxAge;

    SignInDeletion(KeycloakSession session, int maxAge) {
        this.session = session;
        this.maxAge = maxAge;
    }

    @Override
    public Object getResource() {
        return this;
    }

    /** 204 once the sign-in is gone, also when it already was: a caller that got no answer can ask again. */
    @DELETE
    public Response delete() {
        AccessToken token = signedToken();
        if (token == null) return Response.status(Response.Status.UNAUTHORIZED).build();
        if (!CLIENT.equals(token.getIssuedFor()) || !token.hasAudience(CLIENT) || !isFresh(token))
            return Response.status(Response.Status.FORBIDDEN).build();
        String userId = token.getSubject();
        if (isGone(userId)) return Response.noContent().build();

        // Everything else Keycloak asks of a token: a session that still runs, not revoked, a user who isn't disabled
        AuthResult signedIn = new AppAuthManager.BearerTokenAuthenticator(session).setAudience(CLIENT).authenticate();
        if (signedIn == null || !userId.equals(signedIn.user().getId()))
            // Another request may have deleted it since
            return Response.status(isGone(userId) ? Response.Status.NO_CONTENT : Response.Status.UNAUTHORIZED).build();

        try {
            deleteUser(userId);
        } catch (RuntimeException failed) {
            // Of two requests at once, one can find nothing left to delete
            if (!isGone(userId)) throw failed;
        }
        return Response.status(isGone(userId) ? Response.Status.NO_CONTENT : Response.Status.CONFLICT).build();
    }

    /** The access token, if this realm signed it and it hasn't run out. */
    private AccessToken signedToken() {
        AppAuthManager.AuthHeader header =
                AppAuthManager.extractAuthorizationHeaderTokenOrReturnNull(session.getContext().getRequestHeaders());
        if (header == null) return null;
        AccessToken token = session.tokens().decode(header.getToken(), AccessToken.class);
        if (token == null || token.getSubject() == null || !token.isActive()) return null;
        String issuer = Urls.realmIssuer(
                session.getContext().getUri().getBaseUri(), session.getContext().getRealm().getName());
        // An ID token is signed with the same key
        return TokenUtil.TOKEN_TYPE_BEARER.equals(token.getType()) && issuer.equals(token.getIssuer()) ? token : null;
    }

    /** Whether the person signed in just now. A refreshed token keeps the time of the sign-in. */
    private boolean isFresh(AccessToken token) {
        Long signedInAt = token.getAuth_time();
        return signedInAt != null && Time.currentTime() - signedInAt <= maxAge;
    }

    /** Asked in a session of its own, which sees what others have saved by now. */
    private boolean isGone(String userId) {
        AtomicBoolean gone = new AtomicBoolean();
        inItsOwnTransaction(
                work -> gone.set(work.users().getUserById(work.getContext().getRealm(), userId) == null));
        return gone.get();
    }

    /** Saved before the answer says so. */
    private void deleteUser(String userId) {
        inItsOwnTransaction(work -> {
            RealmModel realm = work.getContext().getRealm();
            UserModel user = work.users().getUserById(realm, userId);
            // As Keycloak's own page for it does
            if (user == null || !new UserManager(work).removeUser(realm, user)) return;
            new EventBuilder(realm, work, session.getContext().getConnection())
                    .event(EventType.DELETE_ACCOUNT)
                    .client(CLIENT)
                    .user(userId)
                    .success();
            LOG.info("Deleted a sign-in, as its account was deleted");
        });
    }

    private void inItsOwnTransaction(KeycloakSessionTask task) {
        KeycloakModelUtils.runJobInTransaction(session.getKeycloakSessionFactory(), session.getContext(), task);
    }

    @Override
    public void close() {}
}
