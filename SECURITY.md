# Security policy

## Supported versions

Only the version that is online is supported, which is the `main` branch. Security fixes go to the `develop` branch, and from there into `main`.

## Reporting a vulnerability

Please report vulnerabilities privately, not in a public issue:

1. Open the repository's **Security** tab.
2. Choose **Report a vulnerability**.
3. Describe the problem, how to reproduce it, and what it lets someone do.

Reports are read and answered as soon as possible. Once a fix is merged, the report is closed and, where it helps others, published as a security advisory.

## Scope

In scope: this API's code, its configuration, the Docker image built from this repository, and what it adds to Keycloak: the realms in `docker/keycloak` and `keycloak-theme/production`, and the theme and provider in `keycloak-theme`.

Out of scope: Keycloak, PostgreSQL, AWS and other third-party software themselves (report those to their maintainers), and denial of service through sheer request volume.

Only test against an instance you run yourself, such as the local stack in `compose.yaml`, and never against the one that is online: other people use it. The [security review](docs/SECURITY_REVIEW.md) lists what has been tested and the known remaining risks.
