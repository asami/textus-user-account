# Shared runtime-mode authentication integration

Status: PLANNED; execution and acceptance pending
Decision date: 2026-11-02
Driver: Studio Phase 5 ESS5-01/02/05; App 6.10 ESA610-08 and App 7 ESA7-01/05
Contract: [mode-aware identity](../spec/runtime-mode-authentication.md)

This is a bounded consumer-driven workstream over the existing identity/session
foundation. Preserve completed Phases 1/2 and the later Google OIDC/passkey plan;
do not reopen their history or add a new identity provider for November 10.

- [ ] UA-MODE-01: with CNCF, inventory current debug/seed/auto-login and real
  provider entry routes, normalized subject provenance and session scopes.
  Map existing facilities and name only the concrete shared gaps.
- [ ] UA-MODE-02: supply convenient isolated dev/test identities while retaining
  common authorization and truthful provider-assurance semantics. Participant
  demo/production never select fixture login as a missing-configuration fallback.
- [ ] UA-MODE-03: hand the actual supported participant authentication/session
  contract to Core/Framework and Studio; qualify two-user native/Web login,
  ownership, logout and account/environment separation with existing MODE/UC cases.

First deliver the bounded real participant route; broaden fixture scenarios and
later provider integrations against the same contract. Reuse relevant evidence
and integrated review; no per-mode full-suite requirement or acceptance claim
is introduced by this plan.
