# Phase 2: Federated Login

## Goal

Add provider-agnostic federated login to the existing human-subject account
model without creating a second session, security-context, authorization, or
observability route.

## Stage: Federated Login

Stage Status:
- Current status: IN_PROGRESS
- Owner: textus-user-account
- Update rule: Update `phase-2-checklist.md` with verified evidence before
  changing this status.

## Authoritative Documents

- Design: `docs/design/external-federation-security-integration.md`
- Specification: `docs/spec/external-federation-authentication.md`
- Strategy: `docs/strategy/textus-user-account-strategy.md`

## Boundaries

- Provider tokens never become internal session tokens.
- Provider verification and foreign-subject resolution remain provider-specific
  adapter/component work; CNCF owns transport-safe handoff and normalized
  security-context mechanics.
- Authorization and observability continue at `ActionCall` and `UnitOfWork`.
- Subsystem/service-subject authentication is not part of this phase.

## Commit Boundary

The Phase 2 planning baseline is committed independently in
`textus-user-account`. FL-02 CNCF integration is committed independently as
`cloud-native-component-framework` commit `343e31e1`; unrelated CNCF dirty
work remains outside this phase boundary.

## Checklist

`docs/phase/phase-2-checklist.md` is the authoritative state ledger for this
phase. Its unchecked items define the remaining Phase 2 scope.
