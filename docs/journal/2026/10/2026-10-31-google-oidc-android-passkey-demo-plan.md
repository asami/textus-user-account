# Google OIDC and Android passkey demo plan

Date: 2026-10-31
Status: specification and plan updated; implementation not started by this change

## Decision

Make Google OIDC login a basic reusable capability of `textus-user-account`.
Android may sign in automatically using its existing Google account when the
platform permits. Web users can authenticate to Google with a Google-account
passkey on their nearby Android phone, then enter Textus through OIDC.

The requested demo is PC Web -> Google login -> other-device passkey / QR ->
Android screen-lock verification -> Textus login -> the user's existing
Material. Target the next demo in late November or early December 2026, with
the date still to be fixed. November 10 commitments are unchanged.

## Clarification Of Earlier Discussion

An earlier suggestion prioritized implementing Textus's own WebAuthn server.
That is not required for this scenario. Google verifies its passkey and Textus
verifies Google's authentication response. Existing Google sessions may skip
user verification, so a Google-login success alone is not passkey-demo evidence.
Use a prepared browser/device/account combination that exercises the actual
cross-device ceremony. Do not infer passkey assurance from the UI alone.

Google resource authorization, including Drive/Workspace access, remains
separate from login. Existing explicit provider/subject links and internal
AccessSession / RefreshSession semantics remain intact.

## Planning Changes

- [Specification](../../../spec/external-federation-authentication.md): FAUTH-08
  defines reusable Google login and provider-managed passkey boundaries.
- [Design](../../../design/external-federation-security-integration.md): assigns
  User Account, CNCF/hosting, Flutter Core / Application Framework and provider
  responsibilities.
- [Plan](../../../phase/passkey-unified-authentication.md): GOIDC-01..06 track
  contract/setup, one complete Web route, Android integration, actual cross-device
  acceptance, integrated verification and independent review/demo handoff.
- [Strategy](../../../strategy/textus-user-account-strategy.md): identifies the
  completed Phase 2 foundation and the next planned delivery accurately.

This is a shared component delivery, not an Editing Studio-specific login
implementation. Direct Textus passkeys remain subsequent planned scope.
Consumer implementation is assigned through the shared Flutter contracts; this
documentation change does not implement or deploy those clients.

## References

- [Google: sign in with a passkey](https://support.google.com/accounts/answer/13548313?hl=en)
- [Google: cross-device passkey use cases](https://developers.google.com/identity/passkeys/use-cases)
- [Android: Sign in with Google integration](https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation)
- [Google OIDC](https://developers.google.com/identity/openid-connect/openid-connect)
