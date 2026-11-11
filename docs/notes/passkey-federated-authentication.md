# Passkey / Federated Identity Technical Notes

Date: 2026-09-21

## Decision

`textus-user-account` will treat passkeys and federated login as different authentication paths that converge on the same `UserAccount`.

- Passkey is a local authenticator whose credential is verified by Textus.
- Federated login is an external identity whose authentication is performed by an external Identity Provider.
- Applications consume a common authenticated principal/result and normally do not depend on the path used.
- Existing federated login can bootstrap passkey enrollment for an already identified account.

Clarification (2026-10-31): a Google-account passkey used during Google OIDC
login belongs to the federated path above, not to Textus's local
`PasskeyAuthenticator`. The first delivery supports Android Google sign-in and
Web login with that phone's Google-account passkey; direct Textus WebAuthn is
later work. See the [delivery plan](../phase/passkey-unified-authentication.md)
and FAUTH-08 in the [specification](../spec/external-federation-authentication.md).

## Domain model

```text
UserAccount
  +-- Authenticator *
  |     +-- PasskeyAuthenticator
  |     +-- PasswordAuthenticator
  |     +-- TotpAuthenticator
  |
  +-- FederatedIdentity *
        +-- provider
        +-- subject
        +-- provider metadata
```

Do not collapse `Authenticator` and `FederatedIdentity` into one persistence concept merely because both can establish identity.

### PasskeyAuthenticator

Server-side state should contain only material needed for WebAuthn verification and account management, for example:

- userAccountId
- credentialId
- publicKey / public-key credential data
- signature counter where applicable
- createdAt
- lastUsedAt
- display/management metadata

Private keys and biometric/PIN material remain on the authenticator/platform side.

### FederatedIdentity

The stable mapping key is the external provider identity, normally `provider + subject`, rather than an email address alone. Federation maps the verified external identity to a Textus `UserAccount`.

## Common authentication boundary

The user-account component should expose a common authentication result above individual mechanisms.

```text
Passkey ---------+
Password --------+--> AuthenticationService --> AuthenticationResult / Principal
TOTP ------------+
Federation ------+
```

This allows downstream CNCF Capability/Guard processing to remain independent of Google/Apple/Microsoft/OIDC versus passkey in ordinary cases.

Authentication context should nevertheless preserve mechanism/assurance information so that a Guard can require stronger authentication or step-up authentication for sensitive operations.

## Passkey protocol and implementation

Use WebAuthn/FIDO2 as the server/client protocol boundary.

Server operations are conceptually:

- beginPasskeyRegistration
- completePasskeyRegistration
- beginPasskeyAuthentication
- completePasskeyAuthentication
- listPasskeys
- renamePasskey
- removePasskey

The Scala implementation should hide the selected JVM WebAuthn library behind a Textus SPI. Initial implementation should evaluate Yubico `java-webauthn-server`; WebAuthn4J remains an alternative. Library-specific types must not leak into the domain model or public component operations.

## Client portability

The same server-side WebAuthn semantics are shared by all clients.

- Web: browser WebAuthn API
- Android: Credential Manager / passkey API
- iOS: AuthenticationServices
- Flutter: expose an AuthenticationService/PasskeyProvider abstraction and keep platform adapters below it

RP ID, origins, Android app association, and Apple associated-domain configuration must be treated as deployment/configuration concerns rather than hard-coded domain rules.

## Federation and passkey linking scenarios

### Federated bootstrap of passkey

1. User authenticates through an existing federated provider.
2. `textus-user-account` resolves the `FederatedIdentity` to a `UserAccount`.
3. While that authenticated context is valid, the user requests passkey enrollment.
4. WebAuthn registration challenge/response is verified.
5. Only after successful verification is the new `PasskeyAuthenticator` linked to the same `UserAccount`.
6. Later sign-in can use the passkey without invoking the external provider.

### Federation linking from a passkey session

1. User authenticates with an existing passkey.
2. User requests linking of an external provider.
3. The external provider authentication completes.
4. The verified provider/subject is linked as a `FederatedIdentity` of the current account.

Account-linking must prevent accidental account merging and provider-subject takeover.

## Registration/admission perspective

A WebAuthn registration response is a candidate credential until challenge, RP/origin and credential verification succeeds. Only the verified candidate is admitted as an account authenticator.

This is compatible with the CNCF Candidate-Admission Model, but the first implementation should not block on generalizing the entire flow into CNCF admission infrastructure. Implement and validate the concrete user-account scenario first, then feed reusable semantics back into CNCF.

## Security requirements

- Challenges are single-use and short-lived.
- Verify RP ID and permitted origin/app association.
- Never persist private-key or biometric material.
- Credential IDs must be unique and linked explicitly to an account.
- Adding/removing authenticators and linking/unlinking federation requires an authenticated/step-up context appropriate to the risk.
- Recovery must not silently downgrade the security of passkey-enabled accounts.
- Account linking and recovery paths require audit events.
