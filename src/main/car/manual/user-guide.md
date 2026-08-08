# Textus User Account User Guide

## Purpose

Textus User Account supplies registration, sign-in, session, verification, and
administrative account operations to a CNCF assembly. End users normally reach
these operations through an application's Web or command interface; operators
use the separate management service.

## Deploy the Component

1. Include the `textus-user-account` CAR in the subsystem assembly.
2. Select it as the human authentication provider for multi-user operation.
3. Bind its application datastore to durable storage for production use.
4. Configure the application's anonymous-access and administrative-principal
   policy at the CNCF assembly boundary.
5. Verify the generated CNCF help or OpenAPI document before integrating a
   transport client.

Do not access the component's database from the consuming application. Account
identity is exposed through component operations and the authenticated CNCF
execution context.

## First Successful Flow

Use the generated help or OpenAPI schema to construct the transport request,
then verify this minimal sequence in a non-production datastore:

1. Call `User.register` with `name`, `title`, `loginName`, `email`, and
   `password`. Optional locale and time-zone fields may be
   supplied when the deployment does not use its runtime defaults.
2. Retain the returned account identifier, but never retain the submitted
   password in test output.
3. Call `User.login` with the registered identifier and password.
4. Invoke `User.getMyAccount` using the authenticated execution context and
   confirm that it returns the same account.
5. Call `User.logout` and confirm that the revoked session can no longer access
   the authenticated operation.

Start with `cncf command meta.help org.simplemodeling.textus.UserAccount --format yaml`, then use
`/openapi.json` for the exact request representation supported by the running
assembly. The public component manual is available at
`/man/org.simplemodeling.textus.UserAccount`.

## Register and Sign In

For direct registration, submit the fields declared by `User.register`. When a
two-step onboarding process is required, use `provisionalRegistration` first
and `promoteToFormalRegistration` after verification or approval.

After registration:

1. Call `login` with the supported login identity and password.
2. Retain returned access and refresh material only in secure client storage.
3. Use `refreshAccessToken` before or after access-token expiry according to
   the client policy.
4. Call `logout` for one session or `logoutAll` to revoke all account sessions.

Never log passwords, reset tokens, verification tokens, access tokens, refresh
tokens, or token hashes.

## Use the Web Account Surfaces

When the component is assembled with a Web application, use the component-owned
routes instead of recreating credential or session forms in the consuming CAR:

- `/web/textus-user-account/signin` signs in and accepts `returnTo` for the
  application destination.
- `/web/textus-user-account/signup` creates an account and accepts `returnTo`.
- `/web/textus-user-account/account` reads the current account through
  `User.getMyAccount` and provides the current-session logout action.
- `/web/textus-user-account/password-reset` begins account recovery.
- `/web/textus-user-account/two-factor` and
  `/web/textus-user-account/two-factor/challenge` host second-factor flows.

These routes are session and operation clients. Account data remains owned by
this component, and a consuming application should link to the pages rather
than copy credentials or account records into its own JavaScript state.

## Verify and Maintain an Account

Use `verifyMyEmail` and `verifyMyPhone` for contact verification workflows.
Use `enrollTwoFactor` and `verifyTwoFactorLogin` when the application requires a
second factor. `changePassword` is the authenticated maintenance path;
`requestPasswordReset` followed by `confirmPasswordReset` is the recovery path.

`getMyAccount` reads the account belonging to the current execution principal.
It must not accept an arbitrary account identifier as a substitute for the
authenticated subject.

## Administer Accounts

Administrative clients use the `Management` service:

- provision an account with `createUserAccount`;
- inspect accounts with `listUserAccounts`;
- suspend or restore an account with `updateUserStatus`;
- delete an account with `deleteUserAccount` when policy allows it.

Run these operations only with an explicitly privileged principal. Suspension
is preferable to deletion when audit history or later restoration is required.

## Operational Checks

Before production use, verify:

- the account datastore survives a runtime restart;
- ordinary users cannot invoke management operations;
- one user cannot read or mutate another user's self-service account;
- logout and password reset revoke the sessions required by local policy;
- personal and secret fields are absent from logs and diagnostics;
- backup, retention, and deletion procedures match the deployment policy.

Exact request fields and automatic REST paths are versioned with the CAR. Use
the CNCF runtime help and OpenAPI projection instead of hard-coding undocumented
transport details.

## Troubleshooting

- **Registration is rejected:** check required fields, login-name uniqueness,
  password policy, and whether anonymous registration is enabled by the
  assembly.
- **Login succeeds but authenticated calls fail:** verify that the returned
  session is propagated to CNCF and that the principal appears in the operation
  execution context.
- **A self-service operation reports an authorization error:** do not supply a
  different account identifier; the operation is scoped to the current
  principal.
- **Management operations are denied:** verify the assembly's administrator
  authority mapping. Do not grant ordinary users direct entity mutation access.
- **Accounts disappear after restart:** bind the component application
  datastore to durable storage instead of in-memory storage.
- **Reset or verification never completes:** confirm that the assembly has a
  delivery integration for proof material and that secrets are not being
  truncated, logged, or reused.
