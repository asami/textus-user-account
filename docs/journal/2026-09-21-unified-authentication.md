# 2026-09-21: Unified User Account Authentication

## Context

`textus-user-account` already has user-account authentication concerns and federated-login capability. Passkey support should therefore not be introduced as an isolated login subsystem.

The design question is how local authenticators such as passkeys relate to external identities such as Google, Apple, Microsoft, or another OIDC provider.

## Decision

Model `UserAccount` as the convergence point for multiple ways of proving identity.

Two concepts remain distinct:

1. **Authenticator** — credential verification is owned by Textus. Passkey, password, and TOTP belong here.
2. **FederatedIdentity** — an external Identity Provider performs authentication and Textus maps the verified provider identity to a `UserAccount`.

Both paths produce a common authentication result/principal. This keeps application code and normal authorization independent of the login mechanism.

The authentication context may retain mechanism and assurance information for step-up policies and sensitive Guard decisions.

## Why this matters

Federated login and passkeys complement each other.

The existing federation path is a useful bootstrap mechanism for passkey enrollment: authenticate with an already trusted provider, resolve the account, then enroll a passkey into that same account. Subsequent logins can use the passkey directly.

The reverse is also useful: a passkey-authenticated user can link a new external identity after the provider flow has been verified.

This makes `textus-user-account` an account/identity hub rather than a collection of unrelated login implementations.

## Architecture

```text
                         UserAccount
                             ^
                             |
                  AuthenticationResult
                             ^
                 +-----------+-----------+
                 |                       |
             Authenticator          FederatedIdentity
                 |                       |
        +--------+--------+         provider + subject
        |        |        |               |
     Passkey  Password   TOTP          OIDC/etc.
        |
     WebAuthn
        |
  JVM WebAuthn SPI
```

The WebAuthn implementation is isolated behind an SPI. A JVM library such as Yubico java-webauthn-server can implement that SPI without leaking third-party classes into Textus domain/public APIs.

Client implementations use the platform passkey facilities while preserving the same server protocol: WebAuthn in browsers, Credential Manager on Android, AuthenticationServices on iOS, and thin platform adapters under the Flutter authentication abstraction.

## CNCF relationship

Passkey registration provides a concrete Candidate-Admission scenario: an incoming credential response is only a candidate until the challenge and WebAuthn constraints are verified; successful verification admits it as an authenticator belonging to the account.

This scenario should be retained as an important use case for the CNCF Candidate-Admission work. The user-account implementation should, however, remain deliverable without waiting for all admission abstractions to be generalized.

## Development direction

The next development phase adds the unified authentication model and passkey/WebAuthn path while preserving existing federation behavior. The phase should validate:

- account convergence across federation and passkey
- passkey enrollment and authentication
- linking/unlinking semantics
- common AuthenticationResult/Principal
- assurance/mechanism context
- JVM WebAuthn SPI isolation
- Web/Android/iOS-compatible protocol behavior
- security and recovery behavior
