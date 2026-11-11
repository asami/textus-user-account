# Textus User Account Strategy

## Purpose

This strategy defines the overall direction of `textus-user-account` as the standard human-subject account and authentication component for CNCF/Textus-based systems.

It covers:

- account and profile boundaries
- local credential and session management
- shared CNCF security integration
- future external federation login support

## Strategic Position

`textus-user-account` is the standard human-subject identity component.
It is responsible for user account lifecycle, human authentication, internal session issuance, and alignment with the shared CNCF security model.

It is not intended to be:

- the home of every possible system-subject authentication mechanism
- the home of all application-specific profile or role metadata
- a replacement for CNCF common security-context composition

## Strategic Principles

1. keep `UserAccount` narrow and account/security oriented;
2. keep personal profile concerns outside the account core;
3. use internal `AccessSession` / `RefreshSession` as the standard authenticated-session model;
4. normalize authenticated human subjects into shared CNCF `ExecutionContext(SecurityContext)`;
5. keep authorization and observability anchored at CNCF chokepoints;
6. keep extensibility for application-specific roles and profile-like metadata outside the account core;
7. evolve external-provider login as a federation extension on top of the same session/security model.

## Domain Direction

### UserAccount

`UserAccount` is the identity/account/security object.
It should remain centered on account identity and security state rather than broad profile data.

Typical concerns include:

- email
- login identity
- account status
- verification state
- last login / password lifecycle
- inherited security and audit metadata

Foreign identity owned by an external provider does not belong in `UserAccount`.
If external federation is enabled, provider subject identifiers and linked
claims should live in a dedicated federation-link model.

### UserProfile

`UserProfile` carries broadly common personal profile data and should remain separate from `UserAccount`.

Common profile concerns include:

- name presentation
- birthday
- locale
- time zone
- address
- organization-support attributes when broadly shared

Profile bootstrap inputs accepted during registration should still resolve into
`UserProfile`-side data rather than expanding the account core.
Current runtime may still carry locale/time-zone preferences through
account-linked state until dedicated profile routing is completed.

Application-specific extensions should not bloat the common profile.

### UserRole

Application-specific role data, tenant metadata, workflow-specific profile extensions, and domain-specific classifications should be expressed through application-side `UserRole` families rather than being forced into the common account/profile core.

## Authentication Direction

### Local Authentication

Local authentication is based on persisted credential material separated from the user account itself.

- `Credential` holds local secret-derived data
- raw password material is request-only
- authenticated access results in internal session issuance

### Session Model

The internal session model is the standard authenticated runtime shape.

- `AccessSession`
- `RefreshSession`

This model is reused regardless of how the user authenticated, as long as authentication resolves to a valid human subject.

## CNCF Integration Direction

The common runtime/security boundary remains shared with CNCF.

### CNCF Side

- transport-level credential intake
- session/credential resolution route
- normalized `ExecutionContext(SecurityContext)` construction
- authorization and observability at `ActionCall` and `UnitOfWork`

### textus-user-account Side

- human-subject account lifecycle
- human-subject authentication
- user-session issuance and revocation
- account-oriented identity resolution

When deployed in a subsystem, `textus-user-account` should be auto-wireable as a human-authentication provider by convention, while still allowing descriptor-based override or disablement.

## External Federation Direction

The provider-neutral federation foundation is complete in Phase 2. Real provider
integration is subsequent work on the same security architecture.

Google OIDC is the first standard built-in provider capability, shared by Textus
applications. Its first delivery covers Android automatic sign-in when eligible
and Web login using a Google-account passkey on an Android phone. Target the
late-November / early-December 2026 demo without expanding the November 10 scope.
Provider-managed passkeys require no Textus-owned WebAuthn credential; direct
Textus passkey authentication remains a separate subsequent delivery.

The direction is:

1. keep `textus-user-account` as the human-subject authentication hub;
2. separate local password credentials from external identity linkage;
3. introduce a dedicated external identity-link model such as `FederatedIdentity`;
4. issue normal internal `AccessSession` / `RefreshSession` after successful provider authentication;
5. normalize the final authenticated result into shared CNCF `SecurityContext`.

Policy direction:

- do not use provider tokens as internal session tokens;
- do not auto-merge by email alone;
- use provider subject as the stable foreign identity key;
- keep provider-specific verification/policy behavior behind adapters and metadata.

### Auth Profile

Provider enablement and selection should remain outside the core account model.

The direction is:

- keep `textus-user-account` provider-agnostic;
- choose enabled authentication methods through an `auth profile`;
- choose enabled external providers through the same `auth profile`;
- allow system-level defaults with subsystem overrides and component-level specialization when justified;
- permit explicit provider selection only within the providers enabled by the active profile.

This keeps the public authentication model generic while preserving deployment-level control over which external services are available.

## Scope Boundary

This component should provide the standard user-account solution for enterprise/EC-oriented systems when the common account/profile model is sufficient.

If the shape is not sufficient:

- an application may extend through `UserRole` metadata;
- or the system may replace `textus-user-account` with a custom human-account component that still integrates through the same CNCF security route.

## Current Phase Link

This strategy is reflected in:

- `docs/phase/phase-1.md` for the completed account-component foundation
- `docs/phase/phase-2.md` for the completed provider-neutral federation foundation
- [Passkey and Unified Authentication](../phase/passkey-unified-authentication.md)
  for the planned Google OIDC first delivery and subsequent direct Textus passkeys

Next planned delivery:

- Google OIDC And Cross-Device Login (GOIDC-01 through GOIDC-06 in the unified
  authentication plan); implementation and acceptance remain open.

Supporting discussion records:

- `docs/journal/2026/03/textus-identity-spec-note.md`
- `docs/journal/2026/07/external-federation-login-direction-2026-07-21.md`

Normative federation documents:

- `docs/design/external-federation-security-integration.md`
- `docs/spec/external-federation-authentication.md`
