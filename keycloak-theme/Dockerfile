# syntax=docker/dockerfile:1

# Keycloak with FairShare's sign-in pages and its own additions, which limit sign-ups and delete a sign-in together with
# its account: all are built here, so nobody needs Node or Maven.
# `docker build --target jar --output keycloak-theme/dist_keycloak keycloak-theme` saves only the theme's JAR and the
# list of common passwords, for another Keycloak.

FROM quay.io/keycloak/keycloak:26.8.4@sha256:d6fa62cdbf02f731d58ecc23d26dc90d3696a7bd839d6452189ad19b454bb165 AS original

FROM node:26-bookworm-slim@sha256:91800df00693b328158b9ed5ed77eb28d63afdba500fed37789eed57dc17e214 AS node

FROM maven:3.10.2-eclipse-temurin-27@sha256:f290c21ed5f807f94c4d9cb4bfd7d73fa2be3b3905ee508130352935eea0e23f AS java

# Keycloakify packs the theme with Maven
FROM java AS build
# Node needs libatomic, which this image doesn't have
RUN apt-get update \
    && apt-get install -y --no-install-recommends libatomic1 \
    && rm -rf /var/lib/apt/lists/*
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx
WORKDIR /theme
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY . .
RUN --mount=type=cache,target=/root/.m2 npm run build:jar
# The realm's password policy names this file, one password a line
RUN cat common-passwords/own.txt common-passwords/public.txt > dist_keycloak/common-passwords.txt

FROM scratch AS jar
COPY --from=build /theme/dist_keycloak/fairshare-theme.jar /theme/dist_keycloak/common-passwords.txt /

# Compiled with the libraries of the Keycloak it runs in, so a newer one that it doesn't fit fails here. Keycloak looks
# for addresses, such as the one that deletes a sign-in, only in a JAR with a beans.xml.
FROM java AS sign-up-limit
WORKDIR /sign-up-limit
COPY --from=original /opt/keycloak/lib/lib /keycloak
COPY sign-up-limit .
RUN mkdir -p classes/META-INF/services tests \
    && cp services/* classes/META-INF/services/ \
    && touch classes/META-INF/beans.xml \
    && find src -name '*.java' -exec javac --release 21 -proc:none -cp '/keycloak/main/*:/keycloak/boot/*' -d classes {} + \
    && find test -name '*.java' -exec javac --release 21 -proc:none -cp 'classes:/keycloak/main/*:/keycloak/boot/*' -d tests {} + \
    && java -cp 'tests:classes:/keycloak/main/*:/keycloak/boot/*' com.devspace.fairshare.keycloak.LimitTest \
    && jar --create --file sign-up-limit.jar -C classes .

FROM original AS keycloak
COPY --from=build /theme/dist_keycloak/fairshare-theme.jar /opt/keycloak/providers/
COPY --from=sign-up-limit /sign-up-limit/sign-up-limit.jar /opt/keycloak/providers/
COPY --from=build /theme/dist_keycloak/common-passwords.txt /opt/keycloak/data/password-blacklists/
COPY common-passwords/licence.txt /opt/keycloak/data/password-blacklists/common-passwords-licence.txt

# The hosted Keycloak, chosen with `--target hosted`: optimized for Postgres and one instance without a cluster. It
# creates the realm at its first start, from settings in the environment (hosting/keycloak.fly.toml).
FROM keycloak AS hosted
ENV KC_DB=postgres KC_CACHE=local KC_HEALTH_ENABLED=true
# A fixed time, because Keycloak refuses a JAR whose time differs from the one it saw while building
USER root
RUN touch -m --date=@1743465600 /opt/keycloak/providers/*
USER 1000
RUN /opt/keycloak/bin/kc.sh build
COPY production/fairshare-realm.json /opt/keycloak/data/import/
CMD ["start", "--optimized", "--import-realm"]

# The last stage is what a build without a target gives: the plain Keycloak of the local stack
FROM keycloak
