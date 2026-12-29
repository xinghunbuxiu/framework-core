# AI coding instructions

These instructions apply to this repository and every module below it.

1. Before editing, read `docs/engineering/CODE_STANDARDS.md`,
   `docs/engineering/module-boundaries.json`, and each affected module's `CODE_BASELINE.md`.
   Every module must also have a root README.md explaining its actual responsibilities,
   source entry points, usage and verification, with links to its baseline and common standards.
2. Treat rule IDs marked MUST as acceptance requirements. Do not weaken a rule, exclude
   a module from validation, add a fallback, or update a baseline merely to hide a failure.
3. framework-api contains only generic platform API; kernel owns generic runtime, authorization and isolation; core only assembles startup.
   Authentication implementations and login-method SPI belong to framework-plugin-auth, a required startup plugin loaded by deployment.
   Missing authentication fails startup; never add authentication models, token implementations or provider IDs back to the kernel.
   Each plugin JAR owns its public API, implementation, persistence, workers, configuration and migrations.
   Never require a companion host/contract library or edit Core to introduce a business plugin.
4. Plugins never import io.framework.core or another plugin implementation. Optional plugin dependencies exclude all transitives and package the exact public API subtree only.
   Use explicit imports; fully qualified implementation names are subject to the same boundary checks.
   Declare PluginServiceExport/PluginLifecycle inside the installed plugin. Implement PluginWorker for background executors.
   Quiesce and drain Gate/workers before unregistering exports and releasing the loader; retain failed cleanup for retry.
5. Use DTO/record fields, typed jOOQ fields, enums and owning-contract constants. Do not
   access a jOOQ result by a string such as `record.get("namespace", String.class)`.
   Literal field declarations in JSON Schemas and generated database sources are valid;
   do not create constants for every word or replace typed fields with string maps.
6. App ownership comes from trusted `AppScope`. Every private row access, join, update,
   deletion and background write-back must preserve owner scope. Never infer ownership
   from request IDs, body fields, a global lookup, or a previously separate check.
7. Preserve existing work. Do not revert unrelated files. Preserve historical Flyway
   migrations; add forward migrations. Generate only platform jOOQ models into `framework-persistence`; plugin table models stay in their JAR.
8. Keep comments focused on invariants, trust boundaries, concurrency and failure semantics.
   Update the affected module baseline when its public responsibilities actually change.
9. Run the relevant behavior tests and `scripts/check-code-standards.mjs`, then Maven
   `verify` for affected modules with `-am`. Report actual results and blocked checks.
10. Java formatting and AST rules are enforced by Spotless and Checkstyle in validate.
    Use `mvn spotless:apply`; do not exempt handwritten classes, raise complexity limits,
    or count generated jOOQ sources as handwritten style work. Public SPI comments explain
    ownership and failure/concurrency semantics, not just the method name.

## graphify

When the user types `/graphify`, read and apply the installed graphify skill before
performing graph work. Ordinary code changes do not trigger graph generation.
