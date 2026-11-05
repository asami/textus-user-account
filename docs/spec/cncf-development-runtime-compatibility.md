# User Account development runtime compatibility

Status: development contract; execution and delivery evidence are recorded separately.
Date: 2026-11-05.

## Identity and generation contract

UserAccount `0.6.2-SNAPSHOT` targets CNCF `0.5.3-SNAPSHOT` and Cozy
`0.3.3-SNAPSHOT` using the SimpleModeler `1.1.27-SNAPSHOT` backend.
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
actual SimpleModeler backend version exactly as `1.1.27-SNAPSHOT`, original CML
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
