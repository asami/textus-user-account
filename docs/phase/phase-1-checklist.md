# Phase 1 Checklist: Account Component Foundation

- [x] TU-01 textus-user-account contract freeze
  - Evidence: `docs/journal/2026/03/tu-01-contract-freeze-2026-03-22.md`

- [x] TU-02 package/layout implementation slice
  - Target: Component package override and EntityValue `${package}/entity/*`
    package layout
  - Repositories: `kaleidox`, `cozy`, `simple-modeler`,
    `textus-user-account`

- [x] TU-02 remaining instruction
  - Target: operation metadata integration and runtime/projection visibility
  - Evidence:
    - `runMain org.simplemodeling.textus.useraccount.cli.UserAccountCommandMain --help`
      exposes the CLI command surface
    - `runMain org.simplemodeling.textus.useraccount.cli.UserAccountCommandMain command meta.schema`
      returns component schema with `artifact`, `services`,
      `aggregateCollections`, `viewCollections`, and `operationDefinitions`
