package com.devspace.fairshare.keycloak;

import org.jboss.logging.Logger;

final class Setting {
    private Setting() {}

    /** A limit from the environment. A typing mistake doesn't switch it off, and doesn't keep Keycloak from starting. */
    static int limit(String name, int byDefault) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) return byDefault;
        try {
            int limit = Integer.parseInt(value.strip());
            if (limit >= 0) return limit;
        } catch (NumberFormatException notANumber) {
            // Said below
        }
        Logger.getLogger(Setting.class).errorf("%s must be a number from 0, so it is %d", name, byDefault);
        return byDefault;
    }
}
