# Postman collection

`FairShare.postman_collection.json` holds every endpoint of the API (76, in 106 requests), each with
what it does, who may call it, its fields, its errors and an example response. It runs against the
Docker stack.

## Use it

1. Start the stack, with the API image:

   ```bash
   docker compose --profile app up -d --build --wait
   ```

   The API is then on <http://localhost:8186>, Keycloak on <http://localhost:8080> and Mailpit (the
   emails) on <http://localhost:8025>. The stack needs ports 5432, 8080, 4566, 1025, 8025 and 8186.

2. In Postman, import both JSON files in this folder and select the **FairShare - Docker**
   environment.

3. Run the collection with the Runner, or go through it in order. The folders tell one story: three
   people share a flat, spend money, settle up and get told about it. Requests save the ids they
   create for the ones after them.

Signing in is automatic. Before each request, the collection gets a token from Keycloak and reuses it
until it is about to expire. A request named "... (as alex)" runs as that person, and any other runs
as the `user` variable (`dev` by default). The users are `dev`, `alex` and `sam`, all with the
password `dev-password`.

Uploads send `receipt.png` from this folder. If the Postman app shows the file as missing, select it
in the request's Body tab.

To use the API run by `./gradlew bootRun` instead, set `baseUrl` to `http://localhost:8086`.

## From the command line

```bash
npx newman run postman/FairShare.postman_collection.json \
  -e postman/FairShare-Docker.postman_environment.json --working-dir postman
```

Each request checks its status and the key fields of its answer, so a broken rule shows up as a
failed check.

Each run creates new groups, so it can be repeated, within the API's rate limits. A run makes about 65
calls as `dev` (the limit is 120 a minute) and 3 joins as `sam` (the limit is 10 an hour). Wait a
minute between runs, and after three runs in an hour restart the API, which keeps its counts in
memory:

```bash
docker compose restart app
```

Over a limit, requests answer `429` and the ones after them fail, because the ids they need were
never saved.
