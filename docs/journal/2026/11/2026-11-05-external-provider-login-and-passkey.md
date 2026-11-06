# External login and provider-managed Passkey planning — 2026-11-05

The user requested planning, notes and journal updates across User Account,
Flutter Core and Application Framework for the agreed external authentication
architecture and provider-managed Passkey support.

Owner allocation: Implement Nimbus-backed Google/Microsoft/LINE OIDC and separate GitHub OAuth providers; verify identities and bind ordinary Textus sessions. Preserve GOIDC-01..06 as the Google-first acceptance ledger and subsequent direct WebAuthn scope.

Updated [the development plan](../../../phase/passkey-unified-authentication.md) and added
[the delivery note](../../../notes/external-provider-login-and-passkey.md).
The shared decision covers Nimbus in User Account, linked native/Web clients,
locale recommendations plus Other, Google/Microsoft/LINE OIDC and separate
GitHub OAuth, and provider-owned Passkey ceremonies without asserting Passkey
assurance from OIDC success. Existing direct WebAuthn plans are preserved.

Planning only: no dependency added, implementation, provider configuration,
external login, build or acceptance performed. Existing November 10 demo scope
and active/closed execution status remain unchanged.
