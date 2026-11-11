# Runtime-mode identity and session integration

Decision date: 2026-11-02
Status: adopted integration contract; qualification pending

Consume [CNCF shared mode defaults](https://github.com/asami/goldenport-cncf/blob/main/docs/spec/runtime-mode-security-defaults.md)
and the existing [human authentication contract](external-federation-authentication.md).
Modes do not create a second account/session or authorization system.

- Dev may provision synthetic users and scoped grants and provide optional local
  auto-login through a clearly identified development adapter. Test may inject
  fixture identity facts through the isolated test harness. Neither route may
  label simulated authentication as verified external-provider authentication.
- Participant demo and production use the selected supported real authentication
  provider and ordinary account/session lifecycle. Missing credentials/provider
  configuration cannot fall back to a shared development user or anonymous admin.
  Real provider assertions retain their required validation in every mode.
- Normalize identities into the same CNCF subject and authorization path. User
  and tenant ownership, roles/scopes/capabilities and internal-service delegation
  are not bypassed because of mode. Public clients cannot inject fixture identity,
  provider assurance, server mode or administrator authority.
- Separate synthetic, demo and production account/storage/credential contexts.
  Existing session validity, refresh, logout and revocation rules continue;
  changing mode does not make a fixture session valid against a real deployment.
- Common Core/Framework clients consume safe account/environment information.
  No Book-specific token issuer, login fallback or identity database is introduced.

The November 10 demo can use the currently supported real authentication method
with prepared participant accounts. Google OIDC and direct passkeys retain their
later delivery targets; neither is a prerequisite for mode separation.

Acceptance: MODE-01..05 from the common contract, especially useful dev setup,
equivalent authorization for equivalent grants, rejection of fixture/debug
identity in participant demo/production, session/account separation and actual
phone/Web participant login. Tests of fixture authentication do not qualify a
real provider. Delivery: [integration workstream](../phase/runtime-mode-authentication-integration.md).
