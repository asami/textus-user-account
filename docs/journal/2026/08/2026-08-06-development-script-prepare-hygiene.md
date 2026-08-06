# Development Script Prepare Separation Hygiene

Status: Open hygiene

## Finding

The development launcher path is not prepare-separated. When
`CNCF_LAUNCHER_DEV_DIR` is used, `scripts/cncf-launcher.sh` starts the launcher
through top-level SBT, while `scripts/run-server.sh` has no project-owned
prepare/freshness gate. Dependency bootstrap is separate but is not a
digest-backed runtime preparation contract.

## Required direction

- Add one bounded prepare entry for launcher, component, CAR, dependency, and
  runtime evidence through the shared serialized SBT runner.
- Make the maintained launcher/runtime path consume prepared classpaths and
  manifests without top-level SBT.
- Reject missing or stale evidence by explicit input/artifact digests.
- Do not repeat unchanged preparation in the compile-and-restart repair loop.

## Completion evidence

Prepare succeeds under serialization; launcher/runtime scripts are statically
SBT-free; current evidence launches; missing or stale evidence fails early
without implicit preparation.
