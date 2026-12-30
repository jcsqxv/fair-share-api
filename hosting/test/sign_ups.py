"""Tries the limits on sign-ups and password links, confirming who one is, deleting a sign-in, and joining Google to an
account, in a running Keycloak, as a browser and the API would. It uses networks of its own, and expects these limits:
3 sign-ups and 3 password links an hour, 18 sign-ups a day, and 15 seconds from signing in to deleting the sign-in.
KEYCLOAK_URL is reached as if through the proxy, and DIRECT_URL from an address that isn't the proxy's.

    KEYCLOAK_URL=http://127.0.0.1:... DIRECT_URL=http://127.0.0.1:... VISITOR_ADDRESS_HEADER=... REALM=... APP_URL=https://... MAIL_URL=http://127.0.0.1:... ADMIN=... ADMIN_PASSWORD=... \
      python3 hosting/test/sign_ups.py
"""

import base64
import html
import http.client
import itertools
import json
import os
import re
import secrets
import sys
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

KEYCLOAK = os.environ["KEYCLOAK_URL"]
DIRECT = os.environ["DIRECT_URL"]
HEADER = os.environ["VISITOR_ADDRESS_HEADER"]
REALM = os.environ["REALM"]
APP = os.environ["APP_URL"].rstrip("/")
MAIL = os.environ["MAIL_URL"]
PER_HOUR, PER_DAY, DELETION_MAX_AGE = 3, 18, 15
made_up = itertools.count(1)
OPENID = f"/realms/{REALM}/protocol/openid-connect"
# The example in RFC 7636
VERIFIER, CHALLENGE = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"

FROM_NETWORK = "Too many accounts were created from your network. Try again in an hour."
TODAY = "We can’t take new accounts right now. Try again tomorrow."
LINKS = "Too many links were asked for from your network. Try again in an hour."
LINK_SENT = "If there’s an account with that address"


def check(what, value):
    if not value:
        sys.exit(f"FAILED: {what}")


def send(base, method, path, headers=None, body=None):
    address = urllib.parse.urlsplit(base)
    connection = http.client.HTTPConnection(address.hostname, address.port, timeout=60)
    connection.putrequest(method, path)
    for name, value in headers or []:
        connection.putheader(name, value)
    body = (body or "").encode()
    connection.putheader("Content-Length", str(len(body)))
    connection.endheaders(body)
    answer = connection.getresponse()
    text = answer.read().decode()
    connection.close()
    return answer, text


class Browser:
    """Keeps cookies and follows redirects until one leads to the app. The proxy says once who the visitor is, or as
    often as there are visitors in a list. The visitor makes up another address in X-Forwarded-For each time."""

    def __init__(self, visitor, base=KEYCLOAK):
        self.base = base
        self.headers = [("X-Forwarded-For", f"203.0.113.{next(made_up)}, 198.51.100.254"),
                        ("X-Forwarded-Proto", "https"), ("X-Forwarded-Trusted-Proxy", "true")]
        self.headers += [(HEADER, address) for address in ([visitor] if isinstance(visitor, str) else visitor)]
        self.cookies = {}
        self.page = self.left_to = ""

    def cookies_for(self, path):
        """Each realm has its own, by the same names."""
        return "; ".join(f"{name}={value}" for (name, start), value in self.cookies.items() if path.startswith(start))

    def go(self, address, form=None):
        for _ in range(10):
            if address.startswith(APP):
                self.left_to = address
                return self
            parts = urllib.parse.urlsplit(address)
            headers = [*self.headers, ("Cookie", self.cookies_for(parts.path))]
            body = None
            if form is not None:
                headers.append(("Content-Type", "application/x-www-form-urlencoded"))
                body = urllib.parse.urlencode(form)
            path = parts.path + (f"?{parts.query}" if parts.query else "")
            answer, self.page = send(self.base, "GET" if form is None else "POST", path, headers, body)
            for cookie in answer.headers.get_all("Set-Cookie") or []:
                name, value = cookie.split(";")[0].split("=", 1)
                path = re.search(r"path=([^;]+)", cookie, re.IGNORECASE)
                self.cookies[name, path[1] if path else "/"] = value
            if answer.status not in (302, 303):
                self.page = html.unescape(self.page)
                return self
            address, form = answer.headers["Location"], None
        sys.exit("FAILED: too many redirects")

    def open(self, start="auth", **more):
        query = {"client_id": "fairshare-api", "redirect_uri": f"{APP}/", "response_type": "code", "scope": "openid",
                 "code_challenge": CHALLENGE, "code_challenge_method": "S256"} | more
        return self.go(f"{OPENID}/{start}?{urllib.parse.urlencode(query)}")

    def address(self, name):
        found = re.search(rf'"{name}":\s*"([^"]+)"', self.page)
        check(f"no {name} on the page", found)
        return found[1].replace("\\/", "/")

    def send_form(self, **form):
        return self.go(self.address("loginAction"), form)

    def is_on(self, page):
        return re.search(rf'"pageId":\s*"{page}(\.ftl)?"', self.page) is not None


def sign_up(visitor, email, name="Ama", base=KEYCLOAK):
    browser = Browser(visitor, base).open("registrations")
    return browser.go(browser.address("registrationAction"), {"firstName": name, "email": email})


def worked(browser):
    return browser.is_on("login-verify-email")


def ask_for_link(visitor, email):
    browser = Browser(visitor).open()
    browser.go(browser.address("loginResetCredentialsUrl"))
    return browser.send_form(username=email)


def admin(method, path, body=None, realm=REALM):
    # A token lasts a minute, so each call gets its own
    _, tokens = token("master", client_id="admin-cli", grant_type="password", username=os.environ["ADMIN"],
                      password=os.environ["ADMIN_PASSWORD"])
    headers = [("Authorization", f"Bearer {tokens['access_token']}"), ("Content-Type", "application/json"),
               ("X-Forwarded-Proto", "https")]
    answer, text = send(KEYCLOAK, method, f"/admin/realms/{realm}/{path}".rstrip("/"), headers, body and json.dumps(body))
    check(f"{method} {path} answers {answer.status}", answer.status < 300)
    return json.loads(text) if text else None


def token(realm=REALM, **form):
    answer, text = send(KEYCLOAK, "POST", f"/realms/{realm}/protocol/openid-connect/token",
                        [("Content-Type", "application/x-www-form-urlencoded"), ("X-Forwarded-Proto", "https")],
                        urllib.parse.urlencode({"client_id": "fairshare-api"} | form))
    return answer.status, json.loads(text)


def users():
    return admin("GET", "users/count")


def emails():
    return json.loads(send(MAIL, "GET", "/api/v1/messages")[1])["total"]


users_before, emails_before = users(), emails()

page = Browser("198.51.100.1").open("registrations").page
check("the page for signing up has no address of the app", f'"baseUrl": "{APP}/"' in page.replace("\\/", "/"))

# A name that is too long, and an address that is taken, are other reasons
visitor = "198.51.100.1"
check("the first sign-up works", worked(sign_up(visitor, "taken@example.com")))
for email, name in [("long@example.com", "x" * 300), ("taken@example.com", "Ama")] * 3:
    browser = sign_up(visitor, email, name)
    check("a refused form shows its own mistake", browser.is_on("register") and FROM_NETWORK not in browser.page)
check("mistakes don't count", all(worked(sign_up(visitor, f"edge{i}@example.com")) for i in range(PER_HOUR - 1)))
sent = emails()
browser = sign_up(visitor, "over@example.com", "Ama Over")
check("the next one is refused", browser.is_on("register") and FROM_NETWORK in browser.page)
check("the form keeps what was typed", "over@example.com" in browser.page and "Ama Over" in browser.page)
check("nobody was created above the limit", users() == users_before + PER_HOUR)
check("no email was sent above the limit", emails() == sent)
print(f"ok: {PER_HOUR} sign-ups an hour from one address, whatever X-Forwarded-For says, and mistakes don't count")

with ThreadPoolExecutor(10) as pool:
    results = list(pool.map(lambda i: worked(sign_up("198.51.100.2", f"atonce{i}@example.com")), range(10)))
check(f"{sum(results)} of 10 at once got through", sum(results) == PER_HOUR)
check("as many people as sign-ups that worked", users() == users_before + 2 * PER_HOUR)
print("ok: 10 sign-ups at once don't get past the limit")

for i in range(PER_HOUR):
    check("IPv6 works", worked(sign_up(f"2001:db8:1:1::{i + 1}", f"six{i}@example.com")))
check("a /64 is one network", FROM_NETWORK in sign_up("2001:db8:1:1:ffff::9", "six@example.com").page)
check("the next /64 is another one", worked(sign_up("2001:db8:1:2::1", "sixtwo@example.com")))
print("ok: IPv6 counts by its /64")

for i, visitor in enumerate([[], ["198.51.100.6", "198.51.100.7"], "nonsense"]):
    check(f"{visitor} works", worked(sign_up(visitor, f"unclear{i}@example.com")))
for visitor in ([], ["198.51.100.8", "198.51.100.9"], "198.51.100.8, 198.51.100.9", "something else"):
    check(f"{visitor} counts with the others", FROM_NETWORK in sign_up(visitor, "unclear@example.com").page)
print("ok: visitors without one usable address count together")

# A realm that requires HTTPS refuses everyone who doesn't come through the proxy
admin("PUT", "", {"sslRequired": "none"})
for i in range(PER_HOUR):
    check("without the proxy it works", worked(sign_up(f"198.51.100.{60 + i}", f"direct{i}@example.com", base=DIRECT)))
check("without the proxy, its header was believed",
      FROM_NETWORK in sign_up("198.51.100.69", "direct@example.com", base=DIRECT).page)
admin("PUT", "", {"sslRequired": "all"})
print("ok: only the proxy can say who the visitor is")

made = 5 * PER_HOUR + 1
for i in range(PER_DAY - made):
    check("the day has room", worked(sign_up(f"198.51.100.{10 + i}", f"day{i}@example.com")))
check("the day is full", TODAY in sign_up("198.51.100.99", "late@example.com").page)
check("nobody was created after that", users() == users_before + PER_DAY)
check("one email for each account", emails() == emails_before + PER_DAY)
print(f"ok: {PER_DAY} sign-ups a day from everywhere")

# "nobody" has no account, and gets the same answers
for visitor, email in [("198.51.100.3", "taken@example.com"), ("198.51.100.4", "nobody@example.com")]:
    for _ in range(PER_HOUR):
        check(f"a link for {email}", LINK_SENT in ask_for_link(visitor, email).page)
    browser = ask_for_link(visitor, email)
    check(f"no more links for {email}", browser.is_on("login-reset-password") and LINKS in browser.page)
    check("the form keeps the email", f'"attemptedUsername": "{email}"' in browser.page)
check("one email, as two in a row wait for each other", emails() == emails_before + PER_DAY + 1)
print(f"ok: {PER_HOUR} password links an hour, with the same answer when there is no account")

password = secrets.token_urlsafe(24)
person = "leaving@example.com"
account = {"username": person, "email": person, "emailVerified": True, "enabled": True, "firstName": "Esi",
           "credentials": [{"type": "password", "value": password}]}


def new_person(email):
    """A person of their own, made anew, with their id."""
    admin("POST", "users", account | {"username": email, "email": email})
    return admin("GET", f"users?email={email}")[0]["id"]


def exists(user_id):
    return any(user["id"] == user_id for user in admin("GET", "users?max=1000"))


def tokens_of(browser):
    code = urllib.parse.parse_qs(urllib.parse.urlsplit(browser.left_to).query)["code"][0]
    status, tokens = token(grant_type="authorization_code", code=code, code_verifier=VERIFIER, redirect_uri=f"{APP}/")
    check("signing in works", status == 200)
    return tokens


def signed_in(email):
    browser = Browser("198.51.100.5").open()
    browser.send_form(username=email, password=password)
    return browser, tokens_of(browser)


def refreshed(tokens):
    """New tokens, or None for someone who is gone."""
    status, answer = token(grant_type="refresh_token", refresh_token=tokens["refresh_token"])
    if status == 200:
        return answer
    check("an old token is refused", (status, answer["error"]) == (400, "invalid_grant"))
    return None


def delete_sign_in(access_token=None):
    """As the API does, once it has deleted the account."""
    headers = [("X-Forwarded-Proto", "https")]
    if access_token:
        headers.append(("Authorization", f"Bearer {access_token}"))
    return send(KEYCLOAK, "DELETE", f"/realms/{REALM}/fairshare-sign-in", headers)[0].status


def claims_in(tokens):
    payload = tokens["access_token"].split(".")[1]
    return json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))


def signed_in_at(tokens):
    return claims_in(tokens).get("auth_time")


def confirms(browser):
    """Whether it shows the page for someone who is signed in, which doesn't ask for the email."""
    return browser.is_on("login") and '"usernameHidden": true' in browser.page


first_id = new_person(person)
browser, tokens = signed_in(person)
for keeps in (True, False):
    # Within the same second, Keycloak counts someone as having just signed in
    time.sleep(2)
    browser.open(kc_action="delete_account")
    check("someone who is signed in has to give the password again", confirms(browser))
    browser.send_form(username=person, password=password)
    check("then the page for deleting the sign-in shows", browser.is_on("delete-account-confirm"))
    browser.left_to = ""
    browser.send_form(**({"cancel-aia": "true"} if keeps else {}))
    if keeps:
        check("keeping it leads back to the app", "kc_action_status=cancelled" in browser.left_to)
        check("keeping it keeps it", admin("GET", f"users/{first_id}"))
check("it says that the sign-in is deleted", browser.is_on("info") and "Your sign-in is deleted" in browser.page)
check("and leads back to the app", f'"baseUrl": "{APP}/"' in browser.page.replace("\\/", "/"))
check("nobody has that email any more", admin("GET", f"users?email={person}") == [])
check("no new token for someone who is gone", refreshed(tokens) is None)
check("the email is free, for someone new", new_person(person) != first_id)
print("ok: a sign-in is deleted only after its password, its email is free, and its tokens are refused")

browser, tokens = signed_in(person)
time.sleep(2)
browser.left_to = ""
browser.open(prompt="login", state="mine")
check("the app can ask for the password again", confirms(browser))
check("the page says whose password", f'"attemptedUsername": "{person}"' in browser.page)
browser.send_form(password="not the password")
check("a wrong password leaves one on the page", confirms(browser) and not browser.left_to)
browser.send_form(cancel="true")
answer = urllib.parse.parse_qs(urllib.parse.urlsplit(browser.left_to).query)
check("cancelling answers the app", (answer.get("error"), answer.get("state")) == (["access_denied"], ["mine"]))
browser.left_to = ""
browser.open(prompt="none")
check("cancelling keeps the person signed in", signed_in_at(tokens_of(browser)) == signed_in_at(tokens))
browser.left_to = ""
browser.open(prompt="login").send_form(password=password)
check("confirming makes the sign-in a new one", signed_in_at(tokens_of(browser)) > signed_in_at(tokens))
browser.left_to = ""
browser.open(prompt="login")
sent = emails()
browser.go(browser.address("loginResetCredentialsUrl"))
check("a link for a new password is sent to them", emails() == sent + 1 and confirms(browser) and LINK_SENT in browser.page)
for _ in range(8):
    browser.send_form(password="not the password")
check("a locked account stays on the same page", confirms(browser) and not browser.left_to)
admin("DELETE", "attack-detection/brute-force/users")
print("ok: someone who is signed in confirms with the password alone, or cancels and stays signed in")

admin("POST", "identity-provider/instances", {"alias": "google", "providerId": "google", "enabled": True,
                                              "config": {"clientId": "check", "clientSecret": "check"}})
linked = admin("GET", f"users?email={person}")[0]["id"]
link = {"identityProvider": "google", "userId": "1", "userName": person}
admin("POST", f"users/{linked}/federated-identity/google", link)
browser.open(prompt="login")
check("someone with both can use both", confirms(browser) and "/broker/google/login" in browser.page.replace("\\/", "/"))
check("a password is known", '"hasNoPassword": true' not in browser.page)
for credential in admin("GET", f"users/{linked}/credentials"):
    admin("DELETE", f"users/{linked}/credentials/{credential['id']}")
browser.open(prompt="login")
check("the page knows who has no password", confirms(browser) and '"hasNoPassword": true' in browser.page)
print("ok: someone who signs in with Google confirms there")

admin("POST", "clients", {"clientId": "other", "publicClient": True, "directAccessGrantsEnabled": True, "protocolMappers": [
    {"name": "audience", "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper",
     "config": {"included.client.audience": "fairshare-api", "access.token.claim": "true"}}]})
leaving, staying = new_person("one@example.com"), new_person("two@example.com")
_, others = signed_in("two@example.com")
browser, tokens = signed_in("one@example.com")
old = signed_in_at(tokens)
check("the access token says when the person signed in", abs(time.time() - old) < DELETION_MAX_AGE)
check("without a token", delete_sign_in() == 401)
check("a made-up token", delete_sign_in("a.b.c") == 401)
check("a changed token", delete_sign_in(tokens["access_token"][:-8] + "AAAAAAAA") == 401)
check("an ID token", delete_sign_in(tokens["id_token"]) == 401)
check("a refresh token", delete_sign_in(tokens["refresh_token"]) == 401)
_, foreign = token(client_id="other", grant_type="password", username="one@example.com", password=password, scope="openid")
check("a token for another client", delete_sign_in(foreign["access_token"]) == 403)
time.sleep(DELETION_MAX_AGE + 1)
check("a sign-in that is too old", delete_sign_in(tokens["access_token"]) == 403)
tokens = refreshed(tokens)
check("a refreshed token keeps the time of the sign-in", signed_in_at(tokens) == old)
check("so it is too old as well", delete_sign_in(tokens["access_token"]) == 403)
check("all of them deleted nobody", exists(leaving) and exists(staying))
print("ok: a sign-in is deleted only with the person's own access token, for the app, and soon after signing in")

admin("POST", f"users/{leaving}/federated-identity/google", link | {"userId": "2"})
browser.left_to = ""
browser.open(prompt="login").send_form(password=password)
again = tokens_of(browser)
with ThreadPoolExecutor(5) as pool:
    answers = list(pool.map(delete_sign_in, [again["access_token"]] * 5))
check(f"5 requests at once answer {answers}", answers == [204] * 5)
check("only that person is gone", not exists(leaving) and exists(staying))
check("asking again is fine", delete_sign_in(again["access_token"]) == 204)
check("no new token for someone who is gone", refreshed(again) is None and refreshed(tokens) is None)
check("their session is gone", Browser.is_on(browser.open(), "login") and not confirms(browser))
back = new_person("one@example.com")
check("the email is free, for someone new", back != leaving)
check("the link to Google is gone", admin("GET", f"users/{back}/federated-identity") == [])
check("an old token doesn't delete the new person", delete_sign_in(again["access_token"]) == 204 and exists(back))
check("the other one still gets tokens", signed_in_at(refreshed(others)))
print("ok: it goes with its sessions and its link to Google, once, however often it is asked")

# Another realm of the same Keycloak stands in for Google
stand_in = "/realms/stand-in/protocol/openid-connect"
newcomers = {"join@example.com": "Joining", "bylink@example.com": "Link", "left@example.com": "Left", "new@example.com": "New"}
admin("POST", "", {
    "realm": "stand-in", "enabled": True, "sslRequired": "none", "loginTheme": "fairshare",
    "clients": [{"clientId": "check", "secret": "check", "redirectUris": ["*"]}],
    "users": [{"username": email, "email": email, "emailVerified": True, "enabled": True, "firstName": name, "lastName": "Google",
               "credentials": [{"type": "password", "value": password}]} for email, name in newcomers.items()]}, realm="")
issuer = json.loads(send(KEYCLOAK, "GET", "/realms/stand-in/.well-known/openid-configuration",
                         [("X-Forwarded-Proto", "https")])[1])["issuer"]
admin("DELETE", "identity-provider/instances/google")
# A realm that requires HTTPS takes no provider without it
admin("PUT", "", {"sslRequired": "none"})
admin("POST", "identity-provider/instances", {
    "alias": "google", "displayName": "Google", "providerId": "oidc", "enabled": True, "trustEmail": True,
    "firstBrokerLoginFlowAlias": "first broker login",
    "config": {"clientId": "check", "clientSecret": "check", "clientAuthMethod": "client_secret_post",
               "defaultScope": "openid email profile", "prompt": "select_account", "issuer": issuer,
               "authorizationUrl": f"{KEYCLOAK}{stand_in}/auth", "tokenUrl": f"http://localhost:8080{stand_in}/token",
               "jwksUrl": f"http://localhost:8080{stand_in}/certs", "useJwksUrl": "true", "validateSignature": "true",
               "disableUserInfo": "true"}})


def from_google(email):
    browser = Browser("198.51.100.5").open()
    button = re.search(r'"(/[^"]*/broker/google/login[^"]*)"', browser.page.replace("\\/", "/"))
    return browser.go(button[1]).send_form(username=email, password=password)


def claims_of(browser):
    return claims_in(tokens_of(browser))


def asks_to_join(browser, email):
    return browser.is_on("login") and f'"joinsAccount": "{email}"' in browser.page


sent = emails()
claims = claims_of(from_google("new@example.com"))
check("someone new is in at once", (claims["name"], claims["email_verified"]) == ("New Google", True) and emails() == sent)
check("the token says that they came with Google", claims.get("identity_provider") == "google")

joining = new_person("join@example.com")
browser = from_google("join@example.com")
check("an account with a password asks for it", asks_to_join(browser, "join@example.com") and not browser.left_to)
browser.send_form(username="join@example.com", password="not the password")
check("a wrong password joins nothing", asks_to_join(browser, "join@example.com"))
check("no email until it is asked for", emails() == sent)
browser.send_form(byEmail="true")
check("then one", browser.is_on("login-idp-link-email") and emails() == sent + 1)
browser.send_form(byPassword="true")
check("back to the password", asks_to_join(browser, "join@example.com"))
browser.send_form(byEmail="true")
check("changing over and back sends no second one", browser.is_on("login-idp-link-email") and emails() == sent + 1)
browser.send_form(byPassword="true")
check("nothing is joined yet", admin("GET", f"users/{joining}/federated-identity") == [])
browser.send_form(username="join@example.com", password=password)
check("the right password joins them", claims_of(browser)["sub"] == joining)
check("the next time Google is enough", claims_of(from_google("join@example.com"))["sub"] == joining)
again = claims_in(signed_in("join@example.com")[1])
check("and so is the password", again["sub"] == joining and "identity_provider" not in again)
print("ok: Google joins an account only once its password is right, and then both work")

linking = new_person("bylink@example.com")
browser = from_google("bylink@example.com").send_form(byEmail="true")
text = json.loads(send(MAIL, "GET", "/api/v1/message/latest")[1])["Text"]
link_in_email = re.search(r"https?://\S+/action-token\S+", text)[0]
elsewhere = Browser("198.51.100.5").go(link_in_email)
check("another browser asks first", elsewhere.is_on("info") and admin("GET", f"users/{linking}/federated-identity") == [])
elsewhere.go(elsewhere.address("actionUri"))
check("the link signs nobody in there", elsewhere.is_on("info") and not elsewhere.left_to)
browser.go(browser.address("firstBrokerLoginUrl"))
check("where it began, it goes on", claims_of(browser)["sub"] == linking)
print("ok: a link in an email joins them as well, and only where it was asked for")

admin("POST", "users", {"username": "left@example.com", "email": "left@example.com", "enabled": True, "firstName": "Somebody",
                        "requiredActions": ["VERIFY_EMAIL", "UPDATE_PASSWORD"]})
left, sent = admin("GET", "users?email=left@example.com")[0]["id"], emails()
claims = claims_of(from_google("left@example.com"))
check("a sign-up that was left makes way", claims["sub"] != left and claims["name"] == "Left Google" and not exists(left))
check("without an email", emails() == sent)
print("ok: a sign-up that nobody finished doesn't stand in the way of Google")
