# External Federation Security Integration Design

## Purpose

This design fixes the stable boundary for external federation in
`textus-user-account`. It promotes the agreed direction from the federation
journal into a design authority. It does not introduce a provider-specific
implementation or change the common CNCF transport API.

## Design Intent

External federation is an additional way to establish a human subject. It is
not a second session system and it is not an authorization mechanism.

The canonical path is:

```text
Ingress -> CNCF authentication selection -> human-authentication provider
        -> internal UserAccount -> AccessSession / RefreshSession
        -> CNCF SecurityContext -> ActionCall -> UnitOfWork
```

An external provider assertion is accepted only to establish the human subject.
After that point, CNCF operates on the normal internal session and normalized
security context. Provider access tokens, refresh tokens, and provider session
cookies never become CNCF session tokens.

## Responsibility Split

### CNCF

CNCF owns common, subject-neutral security mechanics:

- receive and structurally parse REST/gRPC credentials and federation callback
  input;
- select an authentication resolver according to resolved subsystem wiring;
- hand the selected resolver only the normalized authentication input;
- construct and propagate `ExecutionContext(SecurityContext)` from a successful
  resolver result;
- enforce authorization and record observability at the `ActionCall` and
  `UnitOfWork` chokepoints.

CNCF does not interpret provider-specific claims, resolve a foreign provider
subject to a `UserAccount`, issue a human session, or access component-owned
identity storage.

### textus-user-account

`textus-user-account` is the human-subject authentication provider. It owns:

- local credential verification and local human-account lookup;
- provider-adapter verification of external assertions and their provider
  subject semantics;
- the persisted `FederatedIdentity` link from a provider plus stable external
  subject to exactly one `UserAccount`;
- the `VerifiedFederatedIdentity` boundary value. Provider adapters construct it
  only after verification and it carries provider, stable external subject, and
  authentication time, never raw assertions, tokens, or claims;
- provider-neutral link creation and verified-identity resolution APIs. The
  resolution API accepts only `VerifiedFederatedIdentity`, resolves only an
  explicit unrevoked link, and issues the normal internal session pair;
- issuing, rotating, revoking, and resolving internal `AccessSession` and
  `RefreshSession` entities;
- returning the normalized human identity/session result that CNCF can turn into
  `SecurityContext`.

It does not parse HTTP/gRPC transport directly, choose a provider outside the
resolved auth profile, construct framework request contexts, or bypass CNCF
authorization and observability chokepoints.

### Provider Adapters

An adapter contains provider-specific protocol behavior: callback exchange,
signature/issuer/audience/expiry verification, and mapping of verified claims
to the stable foreign subject. An adapter must return a verified identity result
or an authentication failure; it must not authorize an operation or mint a
framework session token.

## Google OIDC And Provider-Managed Passkeys

Google OIDC is a standard reusable `textus-user-account` capability. The first
client routes are Android sign-in with an existing Google account and Web
sign-in authenticated by a Google-account passkey on an Android phone.

Responsibility assignment:

| Owner | Responsibility |
| --- | --- |
| `textus-user-account` | Google adapter, verified provider/subject resolution, explicit linking, canonical session issuance and lifecycle |
| CNCF / hosting server | Existing ingress, callback routing, normalized security context and authorization chokepoints |
| Flutter Core | Shared native/Web sign-in adapters, callback/result handoff and internal-session handling |
| Flutter Application Framework | Shared login/account-selection UI and cancellation/error presentation |
| Editing Studio / other clients | Consume the common login facade and existing application authorization |
| Google / browser / Android | Provider authentication, cross-device QR/proximity flow and passkey user verification |

The Web route is application -> Google authentication -> Android passkey user
verification -> Google OIDC result -> Textus internal session. Android may use
automatic Google sign-in when eligible, with interactive selection available.
The provider owns whether fresh user verification is needed. Textus does not
force a passkey ceremony by pretending an account-selection prompt is step-up.

Provider-managed passkeys do not become `PasskeyAuthenticator` records in
Textus. Direct Textus WebAuthn registration/authentication remains a separate
later capability in the unified authentication plan. No direct-WebAuthn server
is required to complete the Google route, and Google resource authorization
remains separate. See FAUTH-08 in the
[specification](../spec/external-federation-authentication.md).

## Invariants

- `Credential` remains local-secret storage and never stores a provider subject
  or provider token.
- A foreign provider subject is resolved by provider plus subject identifier;
  email alone is not an account-linking key.
- `FederatedIdentity` has a provider plus external-subject key. The base API
  rejects an already linked key, and resolution fails closed if malformed data
  contains duplicates rather than selecting an arbitrary account. Deployment
  storage SHALL add a matching unique constraint when schema support is
  available.
- The base resolution API never auto-provisions an account, infers a link from
  email, or revives a revoked link. Linking policy is an explicit higher-level
  decision.
- Every successful human authentication method ends in the same internal
  `AccessSession` / `RefreshSession` model.
- `SecurityContext` carries a normalized principal and session metadata, not raw
  provider credentials or internal bearer/refresh token material.
- Authorization policy is evaluated from the normalized context only at
  `ActionCall` and `UnitOfWork`; provider adapters and account operations do not
  make an independent authorization decision.
- Observability may record the authentication method and provider identifier as
  safe provenance, but must not record raw assertions, tokens, or secret claims.

## Extensibility Boundary

Provider enablement and resolver selection are deployment policy. They are
governed by the system/subsystem/component auth profile and resolved security
wiring, not by provider-specific public operation names such as
`loginWithGoogle`. The current generic API is adapter-facing; it is not a CML
public operation and therefore cannot be called with an unverified provider
subject. Provider-specific protocol implementation remains subsequent work.

## Auth Profile Resolution

`textus-user-account` resolves its auth profile through the established CNCF
component-initialization parameter path. Runtime configuration supplies the
system/subsystem default and a component instance descriptor may override it;
there is no parallel profile inheritance mechanism.

The current profile keys are:

- `textus.user-account.auth.local-password.enabled` (default `true`)
- `textus.user-account.auth.federation.enabled` (default `false`)
- `textus.user-account.auth.federation.providers` (comma-separated provider
  identifiers; empty by default)
- `textus.user-account.auth.federation.custom-providers.enabled` (default
  `false`)

A federation callback must name its provider explicitly. It is dispatched only
when federation is enabled, the provider is enabled by the resolved profile,
and an adapter for that provider is registered. Any other state fails closed;
it does not fall back to local password authentication or another adapter.

## Rollout And Linking Policy

The base rollout policy is explicit linking only. A verified external identity
that has no `FederatedIdentity` link is rejected; it never creates an account,
uses an email claim as a link key, or restores a revoked link. A linking UI or
administrative operation must require a separately authenticated account owner
or manager before it calls the adapter-facing link API.

Google OIDC is the first intended built-in provider, followed by other standard
OIDC providers. It is not represented by a fake trusted-claim adapter: a real
adapter must prove issuer, audience, signature, expiry, nonce/state, and
authorization-code exchange as applicable before producing
`VerifiedFederatedIdentity`. Until that adapter exists, enabling `google` in a
profile fails closed because no adapter is registered.

An application whose account shape or provider policy differs may deploy a
custom human-account component instead of `textus-user-account`. It must expose
an `AuthenticationProvider` that returns the same normalized human
`AuthenticationResult`; CNCF retains session-context propagation,
authorization, and observability chokepoints.

## Shared runtime-mode integration — 2026-11-02

The [identity/profile contract](../spec/runtime-mode-authentication.md) applies
existing account/session and CNCF normalization boundaries to dev/test/demo/
production. Its [bounded workstream](../phase/runtime-mode-authentication-integration.md)
supplies convenient isolated fixture identities and ordinary real participant
authentication without reopening completed Phase 2 or advancing the later Google
OIDC/passkey target. Provider-verification facts are not fabricated by a mode.
