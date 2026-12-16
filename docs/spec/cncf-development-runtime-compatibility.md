# User Account development runtime compatibility

Status: development contract; execution and delivery evidence are recorded separately.
Date: 2026-12-17.

## Identity and generation contract

UserAccount `0.6.2-SNAPSHOT` targets CNCF `0.5.7` and Cozy
`0.3.5` using SimpleModeler `1.1.29`, SimpleModeling Model `0.2.2` and sbt-cozy `0.1.18`.
`project.yaml` owns component identity, compile dependencies
and generation versions. The build selects that Cozy runtime through its normal
resolver and passes the same declared generation pair. Source descriptor, ABI,
generated component metadata and packaged CAR must agree on the development
component coordinate. Published `0.6.0` artifacts remain immutable.

The generator must emit the selected CNCF runtime API: `transitionActions` is a
vector, and resolved actions provide `program` returning
`ExecUowM[ActionExecution]`. A version label or successful compilation of a
consumer does not establish binary compatibility. Generated output must come
from ordinary generation; it must not be patched by hand. An incompatible
generator requires delivery by that producer's owner before CAR qualification.

Generation provenance must identify the selected CNCF and Cozy versions, the
actual SimpleModeler backend version exactly as `1.1.29`, original CML
source and generated artifacts. A nonempty backend version does not establish
the selected backend; ordinary generation must produce this provenance.
The runtime descriptor, generation provenance and packaged copies are retained
with actual validation evidence. The project's runtime `tested` declaration
selects the qualification target; it does not replace an actual successful
qualification receipt.

## Preserved account behavior

The native factory must bootstrap with all five CML status transitions intact:

| Source | Event | Target |
| --- | --- | --- |
| provisional | promoteToFormalRegistration | formal |
| provisional | suspend | suspended |
| registered | suspend | suspended |
| formal | suspend | suspended |
| suspended | restore | registered |

Only registered and formal accounts are authenticatable. The current CML has
no exit, transition or entry actions on these edges; regeneration preserves
that meaning using the current vector-based plan API.

Public operation names and request/result semantics remain unchanged. Account,
public principal and session identity stay distinct. Access and refresh tokens
retain their separate admission rules. Challenge responses do not grant
authenticated access. Expiry, refresh rotation, logout and revocation retain
their native enforcement. Public `expiresAt: Instant` remains required, and
historical rows retain their exact stored expiry. CNCF operation and Entity
guards remain authoritative.

## Self-registration and authentication resource ownership

Public provisional and ordinary registration allocate the account's canonical
EntityId on the server and make its derived public principal the native Entity
owner. Input owner claims cannot select that owner. Group and other access stay
closed. Management creation retains its existing creator/explicit-owner policy;
no historical accounts are migrated. `getMyAccount` continues to use native
Entity read authorization, permitting the account itself and denying another
ordinary account.

Authentication-provider calls acquire their component application datastore
through the public caller-owned constructor. Each call restores its prior
binding and closes only its acquired SQL resource, including nested calls,
structured failures and thrown nonfatal exceptions. A borrowed prior binding
remains usable. Body and cleanup failures retain their structured conclusions.
No connection-limit increase or authorization cache substitutes for release.

## Operation authorization and logout store binding

Factory owner/manager and UserAccount Entity authorization run before the
Action DSL binds its application store. These hooks must resolve the actual
component application store for the duration of the native authorization and
then restore the caller's binding. They reuse the authentication provider's
caller-owned ComponentDataStore acquisition/release boundary: only the acquired
SQL store is closed, once; a prior borrowed binding is never closed. Native
Entity/owner/manager decisions and structured missing/denied results remain
unchanged. An existing foreign account is denied, while a genuinely missing
account stays not found, even when the caller's fallback store is empty.

Public logout must bind the component application store before resolving the
current user or directly loading the current access session. Its Action DSL
binding retains normal action/subsystem ownership and restoration. This does
not widen authorization or introduce a raw-store lookup fallback. Canonical
entropy-only SessionId and historical full EntityId references resolve through
the existing session loader; logout checks account association and active status
and revokes exactly that access session plus its linked refresh session. Other
session pairs remain active. No caller token/ID reconstruction or response-code
translation substitutes for selecting the correct store.

`UserAccountDataStoreUpdateSpec` includes separate fallback versus component SQL
store fixtures at the factory/native operation boundaries. They specify self
success, foreign denial, true missing results, unchanged manager policy,
canonical/full-ID logout and exact pair revocation, with restored borrowed
bindings. Existing repeated/nested authentication resource specifications remain
required. Fixture authorship supplies no executed qualification evidence.

## Executable specification and delivery boundary

- `GeneratedRuntimeCompatibilitySpec` specifies real native factory bootstrap,
  the complete generated graph, current plan representation and generation
  provenance for the selected runtime pair and exact SimpleModeler backend.
- `UserAccountStatusSpec` specifies the complete lifecycle relation, generated
  pair properties, authenticatable states and existing authorization behavior.
- `Phase56UserAccountIdentityMigrationSpec` specifies canonical identity across
  source descriptor, ABI and generated factory at the development coordinate.
- Existing operation, boundary, semantic-type, scalar and datastore
  specifications remain required regression evidence.

The producer owner performs generation, compilation, behavioral checks,
independent review and the selected local CAR delivery. The handoff supplies
the actual source commit, CAR reference, generation/runtime provenance and
check results with remaining limitations. An authored specification is not
successful execution or completed delivery.

Studio separately qualifies the composed CAR through its selected compile and
focused participant HTTP/ownership checks. Producer qualification does not
establish Studio acceptance. This delivery excludes main integration, push,
remote publication, host installation/configuration changes and cloud transfer.
