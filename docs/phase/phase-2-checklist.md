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

- [ ] FL-03 federated identity and generic authentication API
  - Target: define and implement the dedicated identity-link model and
    provider-neutral external authentication API
  - Boundary: no provider-specific `loginWith...` public operation family

- [ ] FL-04 auth profile and provider selection
  - Target: select local/external methods and enabled providers from resolved
    system, subsystem, and component auth profiles

- [ ] FL-05 provider rollout and linking policy
  - Target: define first-provider rollout, explicit linking/auto-provisioning
    policy, and custom human-account component fallback
  - Boundary: email alone never links or merges accounts

- [ ] FL-06 end-to-end verification and deployment documentation
  - Target: prove success and rejection paths, token redaction, normalized
    `SecurityContext`, both security chokepoints, and descriptor-derived
    deployment documentation
