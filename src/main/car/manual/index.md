# Textus User Account Reference Manual

## Component Contract

`UserAccount` owns Textus account identity, credentials, authentication
sessions, and administrative account lifecycle state. It does not own
application-specific profiles, roles, or notification delivery.

The component exposes two services:

- `User`: self-service registration, authentication, verification, and
  credential maintenance.
- `Management`: privileged account creation, status administration, deletion,
  and search.

Passwords are operation inputs only. Persisted credentials contain hashes;
clients must not treat returned records or logs as a place to retain secrets.

## Domain Model

`UserAccount` is the account and security identity. Its state machine supports
provisional, registered, formal, and suspended lifecycle states. Transitions
are performed by the corresponding component operations rather than by direct
entity mutation.

Supporting entities have narrower ownership:

- `UserProfile`: optional generic profile information associated with an
  account.
- `Credential`: a password hash associated with an account.
- `AccessSession`: an issued access token session and its revocation state.
- `RefreshSession`: a renewable session and rotation/revocation state.

Scalar account concepts such as email address, login name, locale, time zone,
token hash, and session reference are modeled as dedicated CML datatypes. Their
wire representation remains compatible with CNCF operation and entity
projection contracts.

## User Service

### Registration

- `provisionalRegistration`: creates a provisional account.
- `register`: creates a normally registered account.
- `promoteToFormalRegistration`: promotes a provisional account after the
  caller supplies the required evidence.

### Authentication and Sessions

- `login`: authenticates credentials and issues session information.
- `refreshAccessToken`: rotates or renews an eligible session.
- `logout`: revokes the selected session.
- `logoutAll`: revokes all sessions owned by the account.
- `verifyTwoFactorLogin`: completes a pending two-factor authentication flow.

### Account Maintenance

- `changePassword`: replaces the credential after current-user authorization.
- `requestPasswordReset`: starts the reset workflow without disclosing whether
  an account exists beyond the operation contract.
- `confirmPasswordReset`: applies a valid reset token and new credential.
- `verifyMyEmail` and `verifyMyPhone`: record successful contact verification.
- `enrollTwoFactor`: enrolls a second authentication factor.
- `getMyAccount`: reads the account represented by the CNCF execution context.
- `lookupUserByLoginName`: resolves an account through the supported login
  identity lookup contract.

## Management Service

- `createUserAccount`: provisions an account under administrative authority.
- `updateUserStatus`: performs an allowed account-state transition.
- `deleteUserAccount`: removes an account according to the component lifecycle
  and authorization rules.
- `listUserAccounts`: searches accounts with the declared filters and
  pagination fields.

Management operations require a privileged CNCF principal. Applications must
not expose them through an ordinary self-service route.

## Security and Data Ownership

The component derives the acting subject from CNCF `ExecutionContext` and
enforces self-service versus administrative boundaries in component logic.
Secret and personal fields retain their CML confidentiality classification.
Callers must use TLS at external boundaries, redact operation diagnostics, and
avoid placing passwords, token hashes, reset tokens, or verification secrets in
URLs or application logs.

Application-specific roles and profile fields belong to the consuming
application or a dedicated profile/authorization component. A consumer should
reference the stable account identifier rather than duplicate account records.

## Persistence

The component uses its configured CNCF application datastore. Production
multi-user deployments must bind a durable shared datastore appropriate for
their availability and backup requirements. Local development may use a local
persistent datastore, but in-memory storage does not preserve accounts or
sessions across runtime restarts.

Generated entity surfaces are integration and administration facilities. Use
the service operations for lifecycle changes so authorization, hashing,
session rotation, and transition rules are not bypassed.

## Runtime Configuration

The assembly, rather than this CAR, owns the environment-specific security
policy. Before enabling account operations, configure:

- a durable CNCF application datastore for accounts, credentials, and sessions;
- the authentication boundary that installs the account principal into the
  CNCF execution context;
- administrative authority mapping for the `Management` service;
- password, access-token, refresh-token, and session-expiry policy;
- delivery integrations for verification and password-reset proof material.

Do not place credentials or token material in component configuration. Exact
configuration keys depend on the selected CNCF runtime and assembly profile and
must be documented by that deployment.

## Failure Contract and Limitations

Operations fail without committing a partial lifecycle transition when input
validation, authorization, credential verification, state transition, or
datastore persistence fails. Clients must distinguish authentication failure
from transport failure and must not retry credential-changing commands without
knowing whether the previous request committed.

The component deliberately does not provide application roles, a domain
profile, consent policy, outbound email or SMS delivery, or an
application-specific account dashboard. Those responsibilities belong to the
consuming assembly or another component. The component-owned signup, signin,
recovery, second-factor, and current-account pages remain generic operation
clients. Generated entity mutation endpoints are not substitutes for the
account lifecycle operations.

## Integration

A consuming assembly includes the `textus-user-account` CAR and selects its
`org.simplemodeling.textus.UserAccount` component as the human authentication
provider. Applications then receive the authenticated
principal through the standard CNCF execution context; they do not call the
component datastore directly.

The authoritative operation schemas, required inputs, multiplicities, and
generated automatic REST paths are projected from the packaged CML and CNCF
OpenAPI/help surfaces. Consult those runtime projections for exact transport
field names.

Component-owned Web account routes include:

- `/web/textus-user-account/signin`;
- `/web/textus-user-account/signup`;
- `/web/textus-user-account/account`;
- `/web/textus-user-account/password-reset`.

Consuming applications should link to these pages and use the CNCF session
context instead of reproducing account state or credential forms.

Use the standard discovery surfaces after assembly startup:

- `cncf command meta.help org.simplemodeling.textus.UserAccount --format yaml` for CLI help;
- `/help/org.simplemodeling.textus.UserAccount` for component help;
- `/man/org.simplemodeling.textus.UserAccount` for this manual;
- `/openapi.json` for the generated REST contract;
- `/mcp` for the runtime MCP endpoint when enabled.

Operation names and payloads are versioned with the CAR. Consumers should pin
the CAR version and regenerate clients when the OpenAPI contract changes.
