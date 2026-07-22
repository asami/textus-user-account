# Federated Login Deployment

## Security Wiring

Deploy `textus-user-account` as the human authentication provider through the
normal subsystem descriptor. Federation does not add a second CNCF provider or
security-context route.

```yaml
subsystem: example
components:
  - name: textus-user-account
security:
  authentication:
    convention: enabled
    fallback_privilege: disabled
    providers:
      - name: user-account
        component: textus-user-account
        kind: human
        enabled: true
        priority: 100
        default: true
```

## Auth Profile

Apply the following component initialization parameters through the established
runtime configuration and component-instance descriptor layers. Runtime values
are the system/subsystem defaults; instance configuration overrides them.

```text
textus.user-account.auth.local-password.enabled=true
textus.user-account.auth.federation.enabled=true
textus.user-account.auth.federation.providers=google
textus.user-account.auth.federation.custom-providers.enabled=false
```

The configuration alone does not trust a provider. The named provider must
have a registered `FederatedAuthenticationAdapter`; otherwise callback ingress
fails closed. Provider client secrets, callback URLs, issuer/audience values,
and JWKS configuration are adapter-specific confidential parameters, not auth
profile fields.

## Verification Matrix

| Scenario | Required result |
|----------|-----------------|
| Local password enabled | Existing local session path remains available. |
| Local password disabled | Login is rejected before credential lookup. |
| Federation disabled or provider not allowed | Callback is rejected with no session. |
| Provider allowed but adapter absent | Callback is rejected with no fallback. |
| Adapter returns a linked verified identity | Ordinary internal access and refresh sessions are issued. |
| Adapter returns an unlinked, revoked, or duplicate identity | Authentication fails and no new session is issued. |

The current executable evidence is `UserAccountDataStoreUpdateSpec` for the
component profile, adapter dispatch, link resolution, session issuance, and
reject paths. CNCF `IngressSecurityResolverSpec` independently proves
transport handoff, secret redaction, `SecurityContext` normalization, and
`ActionCall` / `UnitOfWork` chokepoint propagation.
