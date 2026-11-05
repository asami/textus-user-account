# Phase: Passkey and Unified Authentication

Status: planned
Added: 2026-09-21
Updated: 2026-10-31

## Goal

Extend `textus-user-account` so that passkey/WebAuthn authentication and existing federated login converge on one `UserAccount` and one common authentication result, while keeping local authenticators and external identities explicit domain concepts.

Deliver Google OIDC as a standard reusable component capability first, including
Web login using a Google-account passkey on Android. Direct Textus WebAuthn is
subsequent scope, not a prerequisite for that first delivery.

## Delivery Order And Demo Target

- Phase 2 remains complete: its generic federation foundation and rollout
  policy are not evidence that the real Google adapter is implemented.
- First delivery: Google OIDC, Android automatic/interactive sign-in, and Web
  cross-device Google passkey sign-in. Target: the next demo in late November
  or early December 2026; the exact date is not fixed.
- The November 10 demo scope is unchanged. This work is not added to its
  completion conditions.
- Subsequent delivery: direct Textus WebAuthn and authenticator management below.
  Its existing acceptance scenarios remain planned and are not marked complete
  by a successful Google passkey demo.

Authorities: [federation specification](../spec/external-federation-authentication.md)
(FAUTH-08) and [integration design](../design/external-federation-security-integration.md).

## Stage: Google OIDC And Cross-Device Login

Stage Status:
- Current status: OPEN
- Owner: textus-user-account; Flutter Core / Application Framework own clients
- Update rule: Record actual implementation and acceptance evidence in the
  GOIDC checklist below before changing status; all items are required for closure.

Implement one end-to-end Web login route first, then attach Android sign-in and
the real cross-device passkey scenario. Reuse the completed federation/session
foundation; do not build separate application-specific authentication systems.

- [ ] GOIDC-01 public contract and deployment setup
  - Identify the real begin/callback/session contracts and their owners across
    User Account, CNCF/Studio hosting, and Flutter clients. Configure Google
    client registrations, permitted redirects/platform identities and server
    secrets; prepare an explicitly linked demo user without email auto-linking.
  - Record supported browser/Android versions, account policy, passkey readiness
    and Bluetooth/network prerequisites. Keep secrets outside documentation.
- [ ] GOIDC-02 first complete Web route
  - Implement/register the real Google adapter with required protocol
    verification, including state/nonce and code exchange/PKCE as applicable to
    the selected client flow. Connect the shared Flutter Core / Application
    Framework facade through the hosting server to normal Textus sessions.
  - Demonstrate Google login -> existing UserAccount -> authorized application
    view. Retain existing action/entity authorization and explicit-link rules.
- [ ] GOIDC-03 Android shared login
  - Connect eligible automatic Google sign-in and interactive account selection
    through Core / Application Framework. Demonstrate the same linked user and
    application authorization as Web, without requiring a fresh passkey prompt.
- [ ] GOIDC-04 Web-to-Android passkey acceptance
  - Starting with a Web browser not authenticated to Google, select Google's
    other-device passkey route, scan its QR code with Android, confirm with the
    phone's supported screen-lock verification, and return to the application.
  - Demonstrate access to that user's existing Material. Record the actual
    browser/device/account conditions; skipped Google authentication is not
    evidence of a passkey ceremony. QR/proximity handling remains provider-owned.
- [ ] GOIDC-05 integrated verification and session lifecycle
  - Add executable specifications for verified identity -> explicit link ->
    ordinary sessions, invalid/expired or mismatched provider responses,
    unlinked/revoked identities, and cancellation without new sessions.
  - Verify refresh/logout and subsequent account selection on the joined route;
    distinguish Textus logout from the continuing Google device/browser session.
  - Verify token redaction and that OIDC success alone is not labelled verified
    passkey assurance. No Drive permissions are implied by login.
- [ ] GOIDC-06 independent integrated review and demo handoff
  - Review the joined route once with its specifications and real-client
    evidence; document deployable configuration, remaining limitations and
    repeatable demo setup for other Textus applications.
  - Deliver the basic capability without waiting for direct Textus WebAuthn,
    other identity providers, or Drive authorization features.

## Subsequent Scope: Direct Textus Passkey And Unified Authentication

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

## External providers and provider-managed Passkey — 2026-11-05

Status: PLANNED; separate extension, not a November 10 demo gate.

Implement Nimbus-backed Google/Microsoft/LINE OIDC and separate GitHub OAuth providers; verify identities and bind ordinary Textus sessions. Preserve GOIDC-01..06 as the Google-first acceptance ledger and subsequent direct WebAuthn scope.

Follow the [shared delivery decision](../notes/external-provider-login-and-passkey.md).
Google is first; Microsoft/GitHub/LINE follow without blocking its acceptance.
Existing active work, accepted phases and direct Textus WebAuthn plans remain intact.

- [ ] UA-FED-01: Agree the begin/callback/completion/session and provider-capability contracts with the other two owners; preserve existing identity/authorization boundaries.
- [ ] UA-FED-02: Deliver the owner responsibility above on the connected Google Web/native route, then qualify other enabled providers separately.
- [ ] UA-FED-03: Accept provider-managed Passkey on supported real account/device/browser combinations; distinguish actual ceremony from reused sessions and unverified assurance. No Textus Passkey enrollment is required.
- [ ] UA-FED-04: Verify Japanese/default recommendations and Other access to all remaining enabled providers with Framework/Core; locale does not restrict authentication.
- [ ] UA-FED-05: Record connected success, cancellation, rejection/replay, account isolation, logout and redaction evidence; normal owner tests/review/release apply.
