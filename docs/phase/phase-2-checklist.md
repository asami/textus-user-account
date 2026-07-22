# Phase 2 Checklist: Federated Login

- [x] FL-01 federation foundation
  - Target: preserve account, credential, and internal-session boundaries before
    adding external providers
  - Evidence:
    - `UserAccount` excludes `externalSubjectId`
    - `Credential` is limited to `userAccountId` and `passwordHash`
    - `UserAccountDataStoreUpdateSpec` proves authentication-provider login
      returns a token-redacted linked `AccessSession` / `RefreshSession` pair

- [x] FL-02 CNCF integration route
  - Target: implement transport input handoff, subject-specific resolver
    selection, `SecurityContext` normalization, and `ActionCall` /
    `UnitOfWork` chokepoint propagation
  - Repositories: `cloud-native-component-framework`, `textus-user-account`
  - Authority:
    - `docs/design/external-federation-security-integration.md`
    - `docs/spec/external-federation-authentication.md`
  - Evidence:
    - CNCF commit `343e31e1` adds provider-neutral federation callback accessors
      and rejects unresolved callback material before privilege fallback.
    - `AuthenticationResult` redacts token, assertion, credential, secret, and
      provider callback-state attributes before `SecurityContext` construction.
    - `IngressSecurityResolverSpec` proves normalized principal/session
      propagation into `UnitOfWork`, callback-secret exclusion, and rejection
      of unmatched assertion, authorization-code, and callback-state input.
    - `sbt --batch test` in `cloud-native-component-framework`: 2,260 succeeded,
      0 failed; `git diff --check` passed for the committed slice.

- [x] FL-03 federated identity and generic authentication API
  - Target: define and implement the dedicated identity-link model and
    provider-neutral external authentication API
  - Boundary: no provider-specific `loginWith...` public operation family
  - Evidence:
    - `FederatedIdentity` persists the internal account link, provider, opaque
      external subject, link/authentication timestamps, and optional
      revocation time; its runtime plan is `StoreOnly` and account aggregate
      reads include its records.
    - `VerifiedFederatedIdentity` is the adapter-facing, token-free boundary;
      `authenticateFederatedIdentity` resolves only explicit unrevoked links,
      then issues ordinary linked `AccessSession` / `RefreshSession` records.
    - The base API rejects unlinked and duplicate keys, fails closed for
      malformed duplicate storage, and does not auto-provision, email-link, or
      reactivate a revoked link. Deployment storage must add the matching
      unique constraint once CML schema support is available.
    - `UserAccountDataStoreUpdateSpec` proves opaque subject preservation,
      unlinked/duplicate/revoked rejection without extra sessions, standard
      session-pair issuance, and normalized-result token redaction.
    - `sbt --batch test`: 103 succeeded, 0 failed; focused datastore spec:
      54 succeeded, 0 failed; `git diff --check` passed.

- [x] FL-04 auth profile and provider selection
  - Target: select local/external methods and enabled providers from resolved
    system, subsystem, and component auth profiles
  - Evidence:
    - `AuthenticationProfile` is resolved through declared CNCF component
      initialization parameters, using runtime configuration as the inherited
      default and instance descriptor configuration as the component override.
    - Defaults keep local password authentication enabled and federation
      disabled. The profile controls local password, federation, provider
      allow-list, and custom-provider allowance.
    - A federation callback requires an explicit provider, profile permission,
      and a matching registered `FederatedAuthenticationAdapter`; every other
      case fails closed and cannot fall back to local authentication or another
      provider.
    - `UserAccountDataStoreUpdateSpec` proves local disablement, provider
      allow-list rejection, missing-adapter rejection, and successful selected
      adapter dispatch into the standard internal-session path.

- [x] FL-05 provider rollout and linking policy
  - Target: define first-provider rollout, explicit linking/auto-provisioning
    policy, and custom human-account component fallback
  - Boundary: email alone never links or merges accounts
  - Evidence:
    - The base policy is explicit existing-link resolution only: no first-login
      auto-provisioning, email matching, account merge, revoked-link revival,
      or provider fallback.
    - Google OIDC is the first intended built-in adapter; profile enablement
      without an adapter fails closed. A real adapter must verify issuer,
      audience, signature, expiry, nonce/state, and code exchange as relevant
      before creating `VerifiedFederatedIdentity`.
    - Applications may replace this component with a custom human-account
      component only through the normalized CNCF `AuthenticationResult`
      contract, preserving framework chokepoints.

- [x] FL-06 end-to-end verification and deployment documentation
  - Target: prove success and rejection paths, token redaction, normalized
    `SecurityContext`, both security chokepoints, and descriptor-derived
    deployment documentation
  - Evidence:
    - `docs/deployment/federated-login.md` records the descriptor wiring,
      component auth-profile parameters, adapter-secret boundary, and runtime
      verification matrix.
    - `UserAccountDataStoreUpdateSpec` proves profile enforcement, selected
      adapter dispatch, explicit-link resolution, canonical session issuance,
      token-redacted results, and rejection without additional sessions.
    - FL-02 CNCF evidence in this ledger proves callback transport handoff,
      secret redaction, `SecurityContext` normalization, and authorization /
      observability at `ActionCall` and `UnitOfWork`.
    - `sbt --batch test`: 104 succeeded, 0 failed; `git diff --check` passed.
