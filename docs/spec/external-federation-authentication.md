# External Federation Authentication Specification

## Scope

This specification defines the behavior required when an external federation
provider is enabled for `textus-user-account`. It applies equally to local and
external human authentication at the point where a verified human subject is
normalized for CNCF execution.

## Authentication Contract

### FAUTH-01: Provider-Neutral Ingress

CNCF SHALL accept transport credentials and federation callback input, perform
only transport-safe structural parsing, and select a subject-specific resolver
from resolved security wiring. CNCF SHALL NOT perform provider-specific token
or claim verification in transport code.

### FAUTH-02: Provider Verification

The selected human-authentication provider SHALL verify provider-specific
assertions through its adapter before treating a foreign subject as
authenticated. Verification includes the provider protocol's required
signature, issuer, audience, expiry, and callback-state checks where applicable.

An unverifiable assertion SHALL produce an authentication failure. It SHALL NOT
produce a `SecurityContext`, an internal session, or an authorization result.

### FAUTH-03: Internal Subject Resolution

After verification, `textus-user-account` SHALL resolve the verified foreign
subject to a `UserAccount` through the federation identity-link model. The
matching key is the provider identifier plus the stable external subject.

Email alone SHALL NOT link or merge accounts. Account creation and linking
policy are selected by the active auth profile and are outside this base
resolution contract.

### FAUTH-03a: Identity-Link Base Contract

`FederatedIdentity` SHALL persist `userAccountId`, provider identifier, stable
external subject, link time, last-authentication time, and optional revocation
time. The base API SHALL reject an existing provider plus external-subject key,
and resolution SHALL fail with a state-conflict error if malformed storage
contains duplicate links. Deployment storage SHALL enforce the same unique key
when schema support is available.

The generic resolution API SHALL accept only `VerifiedFederatedIdentity`, which
contains provider identifier, stable external subject, and verified
authentication time. It SHALL NOT accept raw provider assertions, provider
access tokens, provider refresh tokens, callback credentials, or arbitrary
claims.

When the matching link is absent, revoked, or duplicated, the API SHALL return
an authentication or state-conflict failure and SHALL NOT create an internal
session. The base API SHALL NOT auto-provision a `UserAccount`, infer a link
from email, or reactivate a revoked link.

### FAUTH-03b: Auth Profile Selection

`textus-user-account` SHALL resolve local-password and federation enablement
through declared CNCF component initialization parameters. Runtime
configuration supplies the inherited system/subsystem default; an instance
descriptor MAY override it for that component.

Local password authentication SHALL be enabled by default. Federation SHALL be
disabled by default. A federation callback SHALL include an explicit provider
identifier. The provider SHALL be both enabled by the resolved profile and
registered as an adapter before verification is attempted.

A disabled local method, disabled federation, profile-disallowed provider, or
missing adapter SHALL fail closed. Federation input SHALL NOT fall back to local
password authentication, another enabled provider, or privilege fallback.

### FAUTH-03c: Initial Linking And Provider Rollout

The default first-login policy SHALL require an explicit existing
`FederatedIdentity` link. No automatic `UserAccount` creation, email-claim
matching, account merge, or revoked-link reactivation is permitted.

Google OIDC is the first planned built-in adapter. It SHALL verify issuer,
audience, signature, expiry, nonce/state, and authorization-code exchange as
applicable before constructing `VerifiedFederatedIdentity`. A profile-enabled
provider without such an adapter SHALL fail closed.

An application MAY replace `textus-user-account` with a custom human-account
component. The replacement SHALL return the same normalized human
`AuthenticationResult` contract to CNCF and SHALL NOT bypass the framework
security or observability chokepoints.

### FAUTH-04: Canonical Session Issuance

A successful human authentication SHALL issue the ordinary linked internal
`AccessSession` / `RefreshSession` pair for the resolved `UserAccount`.

The resulting normalized authentication result SHALL identify:

- a user principal;
- an access-session identifier;
- the linked refresh-session identifier;
- authenticated and expiry times; and
- safe session metadata needed for execution.

Provider tokens, provider cookies, raw access tokens, and raw refresh tokens
SHALL NOT be included in the normalized ingress authentication result or in
`ExecutionContext(SecurityContext)`.

The result MAY include `authenticationMethod=federated` and the provider
identifier as safe provenance. It SHALL NOT include the external subject.

### FAUTH-05: Security Context Normalization

CNCF SHALL construct `ExecutionContext(SecurityContext)` after the selected
resolver returns a successful normalized result. The resulting context SHALL
represent the subject as `SubjectKind.User` for human authentication and SHALL
be independent of whether the subject used local credentials or federation.

### FAUTH-06: Chokepoint Enforcement

Authorization and observability SHALL use the normalized
`ExecutionContext(SecurityContext)` at both of these framework chokepoints:

- `ActionCall` execution;
- `UnitOfWork` execution.

Neither transport code, provider adapters, nor `textus-user-account` session
issuance SHALL bypass those chokepoints or grant operation access directly.

### FAUTH-07: Audit Safety

Authentication observability MAY include the authentication method and provider
identifier. It SHALL NOT include raw credentials, provider assertions, provider
tokens, internal bearer tokens, refresh tokens, or secret provider claims.

### FAUTH-08: Google OIDC As A Standard Component Capability

Google OIDC login SHALL be a standard built-in capability of
`textus-user-account`, reusable by Textus applications rather than implemented
as an Editing Studio-specific authentication path. Availability SHALL remain
controlled by the existing auth profile; standard capability does not mean
enabled by default.

The supported client experiences SHALL include:

- Android sign-in using an existing Google account, including automatic sign-in
  when the platform, prior authorization, and user settings permit it;
- Web sign-in through Google, including Google authentication with a passkey
  available on a nearby Android phone. The user selects the other-device
  option, scans the provider/browser QR code, and confirms on the phone.

Both experiences SHALL use verified Google identity and the existing explicit
`FederatedIdentity` link to issue ordinary internal sessions for the same
`UserAccount`. They SHALL NOT require enrollment of a Textus-owned passkey.
Automatic sign-in SHALL NOT bypass provider verification or account linking.
Clients SHALL retain an interactive account-selection route when automatic
sign-in is unavailable or the user wants a different account.

Google and the platform own passkey verification, device proximity checks, QR
interaction, and biometric/PIN verification. Textus SHALL NOT generate a
substitute QR authentication protocol or receive passkey private keys or
biometric data. Provider login sessions may skip a fresh authentication screen;
neither account selection nor OIDC login alone guarantees a passkey ceremony.

Textus SHALL classify this path as federated Google authentication. It SHALL NOT
claim passkey authentication or a particular assurance level solely from the
client UI, Android device presence, or successful OIDC login. Such claims require
verified provider evidence with defined semantics; absent that evidence, the
specific provider-side authentication mechanism remains unknown.

Google Drive/Workspace resource authorization SHALL remain separate from login.
This capability SHALL NOT implicitly grant Drive scopes or convert Google
resource tokens into Textus session credentials.

## Required Verification

- Android automatic sign-in (where eligible) and interactive selection SHALL
  reach the same canonical internal-session path as Web Google sign-in.
- A real Web-to-Android Google passkey ceremony SHALL be demonstrated on a
  supported browser/device combination with Bluetooth enabled and a prepared
  Google-account passkey. An already-authenticated Google session that skips
  the ceremony proves federation only, not this cross-device scenario.
- Cancellation, invalid provider responses, and unlinked/revoked identities
  SHALL NOT create a new internal session. Logging out of Textus SHALL end the
  applicable Textus session according to its existing logout contract without
  promising to log the device out of Google.

- Local authentication-provider login SHALL prove that the returned access
  session is linked to an active refresh session for the same `UserAccount` and
  that the normalized result is token-redacted.
- A future external-provider adapter SHALL prove that a verified callback follows
  the same canonical session and `SecurityContext` path as local authentication.
- A rejected provider assertion SHALL prove that no internal session and no
  authenticated `SecurityContext` are created.
- Framework integration SHALL prove that both `ActionCall` and `UnitOfWork`
  receive the normalized context and perform their existing authorization and
  observability responsibilities.
