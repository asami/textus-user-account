# Phase 10

## Work Items

- [x] TU-01 contract freeze (command/query boundary, failure expectation, package contract)
- [x] TU-02 package/layout implementation slice
  - [x] Component package configurability implementation
  - [x] EntityValue package layout `${package}/entity/*` implementation
  - [x] Cross-repo focused verification green and final promotion to DONE
- [x] TU-02 remaining instruction (operation metadata / runtime alignment)
  - [x] CLI command surface exposed
  - [x] `meta.help` / `meta.describe` / `meta.schema` visibility fully verified
  - [x] command/query execution policy alignment fully verified
- [ ] TU-03 external federation login design slice
  - [x] TU-03a account/profile boundary impact fixed
  - [x] TU-03b local authentication and federation separation fixed
  - [x] TU-03c session-model reuse policy fixed
  - [ ] TU-03d CNCF integration responsibility split fixed
  - [ ] TU-03e external federation domain/API direction fixed
  - [ ] TU-03f auth-profile and provider-selection policy fixed
  - [ ] TU-03g scope boundary and provider rollout policy fixed

## Notes

- TU-02 is promoted to DONE after focused checks pass in touched repositories.
- TU-03 is currently a design-phase item.
- Current direction: add external federation through a dedicated identity-link entity and continue to issue normal internal sessions after provider authentication.
- Current direction: keep the `textus-user-account` core provider-agnostic and choose enabled authentication methods/providers through system/subsystem/component `auth profile` policy.
- TU-03a is now fixed: `UserAccount` excludes external provider subject linkage while locale/time-zone remain temporary account-linked runtime preferences until dedicated profile routing is completed.
- TU-03b is now fixed: `Credential` remains local-secret storage (`passwordHash`) only, while the current authentication-provider login path is explicitly treated as local login reuse rather than external federation linkage.
- TU-03c is now fixed: authentication-provider login issues and restores the ordinary linked `AccessSession` / `RefreshSession` pair without exposing either raw internal token through the normalized authentication result.
- TU-03 is decomposed to match the current strategy structure so that phase execution can track each design decision surface explicitly.
- Strategy reference: `docs/strategy/textus-user-account-strategy.md`
