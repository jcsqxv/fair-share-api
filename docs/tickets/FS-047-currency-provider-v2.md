# FS-047: Currency lookups fail against the exchange rate provider

**Type:** bugfix · **Scope:** currencies · **Branch:** `bugfix/FS-047-currency-provider-v2` (from `develop`)

## Problem

Found during the Phase 5 ZAP scan (`docs/SECURITY_REVIEW.md`, R2).
`ExchangeRateCacheService` is written for the Frankfurter **v2** API, but
`app.exchange-rates.provider-url` defaulted to **v1**:

| Endpoint | v1 (old default) | v2 |
|---|---|---|
| `/currencies` | Returns a map, not a list, so parsing fails | Returns a list, but 40 entries have `"iso_numeric": null`, which the DTO declared non-null, so parsing fails |
| `/rate/{base}/{quote}` | 404 | Works |

As a result, `GET /api/v1/currencies/supported`, creating a group, changing the
account currency and converting expense amounts all returned 500. No test
caught it, because every test mocked the provider.

The v2 list also includes 35 crypto entries, 4 metals and six codes that
`java.util.Currency` doesn't know or that have no minor units (`CMD`, `CNH`,
`GGP`, `IMP`, `JEP`, `XDR`). `getMinorUnitMultiplier` relies on
`java.util.Currency`, so a group in one of them would fail on its first
conversion.

## Changes

1. Default the provider URL to `https://api.frankfurter.dev/v2` (README updated).
2. Make `iso_numeric` nullable and add `type` to `ProviderCurrencyDTO`.
3. Offer only entries with `type = "currency"` that `java.util.Currency`
   recognises with defined minor units (155 of 200 at the time of writing).
4. A provider failure, or an empty list, throws `ServiceUnavailableException`
   (503) and is not cached. Rate lookups keep their stale-cache fallback.
5. Log a warning at startup when the configured URL doesn't end in `/v2`.

## Tests

`ExchangeRateProviderContractTest` replays real v2 responses
(`src/test/resources/fixtures/frankfurter/`) from a local HTTP server:

- [x] The currency list parses, including entries with null fields.
- [x] Only USD, EUR and GHS remain from a fixture that also has BTC, XAU, GGP and XDR.
- [x] The v2 rate response parses.
- [x] A provider error and an empty list both give `ServiceUnavailableException`.
- [x] A non-v2 URL logs a warning; v2, with or without a trailing slash, doesn't.
- [x] The shipped default URL is v2.

## Done when

- [x] `./gradlew ktlintCheck test` passes.
- [x] Commits follow `.github/git-commit-instructions.md`, with `Refs: FS-047`.
- [ ] PR opened against `develop`.

## Not covered

- Groups or users already stored with a currency that's no longer offered.
  There shouldn't be any, because validation has always failed, but this fix
  doesn't touch stored data.
- If `EXCHANGE_RATE_API_URL` is set to the v1 URL anywhere, it must be
  updated; the startup warning points this out.
