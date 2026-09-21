# Phase: Passkey and Unified Authentication

Status: planned
Added: 2026-09-21

## Goal

Extend `textus-user-account` so that passkey/WebAuthn authentication and existing federated login converge on one `UserAccount` and one common authentication result, while keeping local authenticators and external identities explicit domain concepts.

## Scope

### Domain/model

- Introduce/refine `Authenticator` as the account-owned local authentication abstraction.
- Add `PasskeyAuthenticator`.
- Represent federation as `FederatedIdentity` keyed by provider and stable external subject.
- Remove the need to treat a single `externalSubjectId` on `UserAccount` as the long-term federation model.
- Define common `AuthenticationResult` / authenticated principal semantics.
- Preserve authentication mechanism and assurance metadata for Guard/step-up use.

### Passkey/WebAuthn server

- Add begin/complete passkey registration.
- Add begin/complete passkey authentication.
- Add list/rename/remove passkey management operations.
- Add challenge lifecycle and replay prevention.
- Validate RP ID, allowed origin/application association, credential response, and account binding.
- Persist public credential material only.
- Introduce a WebAuthn SPI and an initial JVM implementation; evaluate Yubico java-webauthn-server first and keep WebAuthn4J as an alternative.
- Keep third-party SDK types behind the SPI.

### Federation integration

- Preserve existing federated-login behavior.
- Map successful federation through `FederatedIdentity -> UserAccount`.
- Support federation-authenticated passkey enrollment.
- Support linking a federated identity from an authenticated account session.
- Define unlink rules and protection against account takeover/accidental account merge.

### Client interoperability contract

Define the server contract so the same account/passkey implementation supports:

- browser WebAuthn
- Android Credential Manager
- iOS AuthenticationServices
- Flutter platform adapters

Platform-specific UI and native adapter implementation are outside this repository except for protocol/contract fixtures needed for interoperability testing.

### Security/recovery

- Require appropriate authenticated or step-up context for authenticator/federation management.
- Define recovery behavior that does not silently weaken passkey-enabled accounts.
- Record auditable events for credential and identity linking changes.

### CNCF integration

Treat successful passkey registration as a concrete Candidate-Admission scenario. Do not make completion of the general CNCF Candidate-Admission infrastructure a prerequisite for this phase; capture reusable findings for later CNCF generalization.

## Acceptance scenarios

1. A federated-login user can enroll a passkey into the same existing `UserAccount`.
2. The user can subsequently authenticate with that passkey without federation.
3. A passkey-authenticated user can link a verified federated identity.
4. Multiple passkeys can belong to one account and be managed independently.
5. A provider/subject cannot be silently rebound to another account.
6. WebAuthn challenge replay and invalid RP/origin responses are rejected.
7. Application-facing authentication receives the same principal/result abstraction regardless of federation or passkey.
8. Authentication context retains enough assurance/mechanism information for a higher-level Guard to request step-up behavior.
9. WebAuthn library implementation can be replaced without changing the public domain/component API.

## Out of scope

- Replacing platform credential stores or synchronizing private passkey keys in Textus.
- Implementing biometric verification in the server.
- Generalizing all Candidate-Admission behavior in CNCF.
- Making passkey the only supported authentication method.
