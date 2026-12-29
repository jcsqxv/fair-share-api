package com.devspace.fairshare.keycloak;

import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

/** Puts {@link SignInDeletion} at {@code /realms/<realm>/fairshare-sign-in}. */
public class SignInDeletionFactory implements RealmResourceProviderFactory {
    private int maxAge;

    @Override
    public String getId() {
        return "fairshare-sign-in";
    }

    @Override
    public void init(Config.Scope config) {
        // The API takes a sign-in of up to 5 minutes, and this leaves it a minute to delete the account first
        maxAge = Setting.limit("SIGN_IN_DELETION_MAX_AGE_SECONDS", 360);
    }

    @Override
    public RealmResourceProvider create(KeycloakSession session) {
        return new SignInDeletion(session, maxAge);
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {}

    @Override
    public void close() {}
}
