# Framework Core

Clean implementation of the Framework Core platform. No legacy application code is copied into this repository.

## Maven modules

- framework-api: stable Java SPI and contracts consumed by Core and independently released plugins. It contains no Spring, persistence, or database implementation.
- framework-core: runnable platform application containing Node, Gate, Auth, PostgreSQL persistence, and runtime infrastructure.

Plugins depend on framework-api, never on framework-core implementation packages. Each plugin is versioned and released independently.

## Plugin package contract

A plugin JAR contains:
- META-INF/framework/plugin.json: versioned metadata validated against the schema shipped by framework-api;
- META-INF/services/io.framework.api.plugin.FrameworkPluginProvider: exactly one provider class declaration;
- a sibling file named <artifact>.jar.sha256 containing exactly the artifact's 64-character SHA-256 digest.

The scanner verifies package metadata and integrity, checks framework-api compatibility and plugin dependencies, rejects duplicate Action identifiers, and returns dependency-ordered descriptors. It does not load the provider class or execute plugin code. The scanner is implemented but is not yet wired to installation or runtime lifecycle operations. SHA-256 detects artifact corruption; it does not authenticate the publisher. Version 1 remains first-party/trusted only.

## Technology baseline

- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

## Platform bootstrap

Application startup idempotently creates the reserved SYS/PLATFORM NodeType and the single active platform root Node. Their reserved IDs are stable; the bootstrap fails fast if those IDs already contain conflicting records.

## Run

Set DATABASE_URL, DATABASE_USERNAME, and DATABASE_PASSWORD, then run:

```bash
mvn -pl framework-core -am install
mvn -pl framework-core spring-boot:run
```

Run unit and PostgreSQL integration tests from the repository root:

```bash
mvn verify
```

The integration tests require Docker.
