# Framework Core

Clean implementation of the Framework Core platform. No legacy application code is copied into this repository.

## Maven modules

- framework-api: stable Java SPI and contracts consumed by Core and independently released plugins. It contains no Spring, persistence, or database implementation.
- framework-core: runnable platform application containing Node, Gate, Auth, PostgreSQL persistence, and runtime infrastructure.

Plugins depend on framework-api, never on framework-core implementation packages. Each plugin is versioned and released independently.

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
