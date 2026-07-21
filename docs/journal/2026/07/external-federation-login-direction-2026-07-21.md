# External Federation Login Direction (2026-07-21)

## Context

`textus-user-account` currently provides human-subject authentication centered on:

- local credential verification
- `AccessSession` / `RefreshSession`
- integration with shared CNCF `ExecutionContext(SecurityContext)`

External login via major providers such as Google and Facebook has been discussed as the next authentication extension.

## Confirmed Current State

- `Credential` is currently password-oriented and stores `passwordHash`.
- `AccessSession` and `RefreshSession` are already modeled independently from the credential form.
- existing notes treat OAuth/OIDC-style external federation as deferred future work.
- CNCF-side common security responsibility remains:
  - transport-level credential intake
  - credential/session resolution
  - normalized `SecurityContext` construction
  - authorization / observability at `ActionCall` and `UnitOfWork`

## Direction

External login should be added as a federation extension of the human-subject authentication model, not as a replacement of the current session/security integration route.

The recommended direction is:

1. keep `textus-user-account` as the human-subject authentication hub;
2. keep local password `Credential` separate from external identity linkage;
3. introduce a separate persisted entity for external federation identity;
4. reuse existing `AccessSession` / `RefreshSession` after successful external authentication;
5. continue to normalize the authenticated result into shared CNCF `SecurityContext`.

## Proposed Domain Shape

A dedicated external-identity entity should be introduced instead of overloading `Credential`.

Candidate shape:

- `FederatedIdentity`
  - `userAccountId`
  - `provider`
  - `externalSubject`
  - `externalEmail`
  - `emailVerifiedAt`
  - `linkedAt`
  - `lastAuthenticatedAt`
  - optional provider-profile snapshot / selected claims
  - `revokedAt`

This keeps password-secret management and external-subject linkage clearly separated.

It also means the external provider subject should not remain as a direct
`UserAccount` attribute. `UserAccount` stays focused on internal account and
security state. Locale/time-zone preferences may still remain on current
account-linked runtime paths temporarily, but provider subject linkage should
move out of `UserAccount` into the federation-link side first.

## Operational Direction

External login should follow this flow:

1. client/browser starts login with an external provider;
2. callback result is received;
3. provider token / subject is verified;
4. `FederatedIdentity(provider, externalSubject)` resolves the internal `UserAccount`;
5. internal `AccessSession` / `RefreshSession` is issued;
6. the authenticated subject is normalized into CNCF `SecurityContext`.

## Policy Notes

- do not treat an external provider token itself as the internal session token;
- do not merge accounts by email alone;
- treat `externalSubject` as the provider-side stable identity key;
- keep provider-specific differences inside provider adapters and metadata rather than leaking them into the core account model;
- preserve authentication method / provider in observability and audit records.

## Scope Recommendation

The implementation should be framed as a general external federation mechanism rather than as separate ad hoc `googleLogin` / `facebookLogin` features.

Provider-specific support may still start with Google as the first implementation target, followed by Facebook and others, but the domain/API direction should be provider-agnostic.

## Auth Profile Direction

Provider selection should not be hard-coded into the `textus-user-account` core model.

The preferred direction is:

1. keep the component provider-agnostic;
2. decide enabled authentication methods and external providers through an `auth profile`;
3. allow profile definition at component or subsystem/system level;
4. allow explicit individual-provider selection in the profile;
5. keep provider-specific implementation behind adapters while the domain/API surface remains generic.

In this direction:

- `textus-user-account` provides the common federation mechanism;
- system/subsystem/component configuration chooses which providers are available;
- request-time provider selection is allowed only within the providers enabled by the active profile.

This avoids API proliferation such as `loginWithGoogle`, `loginWithFacebook`, and similar per-provider public operation families.

## Auth Profile Responsibilities

An `auth profile` should govern:

- whether local password authentication is enabled;
- whether external federation is enabled;
- which built-in providers are enabled;
- whether custom providers are allowed;
- account auto-provisioning policy on first external login;
- account-linking policy;
- trust rules such as verified-email requirements;
- provider-specific constraints and metadata.

The placement direction is:

- system-level default profile;
- subsystem-level override when needed;
- component-level specialization only when justified.

This preserves a common default while allowing deployment-specific variation.

## Provider Direction

The built-in provider model should remain extensible.

Typical built-in candidates include:

- Google
- Apple
- Microsoft
- LINE
- GitHub
- Facebook
- Amazon

The implementation direction should prefer standard OIDC/OAuth-compatible provider registration where possible, with room for explicit custom-provider definitions.

## Open Issues

- whether first external login should auto-create `UserAccount`
- how existing local accounts are linked to external identities
- how `auth profile` is represented and inherited across system/subsystem/component levels
- whether public operations should be fully provider-generic or expose limited provider hints
- where callback/token verification logic is split between CNCF-side common facilities and `textus-user-account`
- how provider trust/policy differences are declared
