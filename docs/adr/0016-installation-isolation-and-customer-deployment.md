# ADR-0016: Installation Isolation and Customer Deployment Topology

- Status: Accepted
- Date: 2026-12-14
- Scope: Framework installation identity, Auth/OAuth isolation, customer deployment

## Context

Framework is intended to be deployed by multiple customers. Customer A may operate one installation and customer B another. This is distinct from multiple organizations or stores hosted inside one shared Framework installation.

## Decisions

### 1. Independent installation is the default customer topology

Each independently deployed Framework installation is its own security and identity boundary. It owns its own:

- database and Flyway migration history;
- Auth HUMAN identities, sessions, roles, SERVICE identities and credentials;
- OAuth client registrations, grants, authorization codes, access tokens and refresh tokens;
- issuer identifier and canonical public URLs;
- signing keys, token hashing/pepper secrets, encryption keys and cookie secrets;
- Gate configuration, Node registry, plugin lifecycle state and audit records.

No runtime identity, OAuth grant, session, client registration, or token is shared between installations by default.

### 2. Identifier uniqueness is installation-scoped

OAuth client_id uniqueness is scoped to one Auth issuer/database, not globally across all customer installations. Two installations may independently issue the same client_id without collision. Tokens must be validated only by their issuing installation and must be bound to that installation's issuer and resource audience.

Never accept a token merely because its signature or opaque token hash is valid in another installation. Issuer, audience/resource, client, grant, HUMAN session and token status must all be validated by the issuing Auth authority.

### 3. No shared secrets across customer installations

Installation secrets are generated independently at provisioning time. Do not ship a universal signing key, Client Secret, SERVICE credential, cookie secret, or token pepper in the Framework artifact or sample configuration. Secret rotation and backup/restore are installation-local operations.

### 4. Shared-host deployment still requires logical isolation

Two installations may share physical infrastructure only if they retain separate databases or separately isolated database schemas/roles, independent secret sets, separate service identities, and isolated network/configuration boundaries. A shared PostgreSQL server does not make two installations one security domain.

### 5. Multi-tenant hosting is a separate deployment mode

A single Framework installation serving multiple customer tenants is not equivalent to independent installations. It requires an explicit tenant model and tenant-scoped authorization across HUMAN identities, roles, OAuth clients/grants, SERVICE identities, Nodes, plugin configuration, data access, audit records, and Gate invocation context.

Tenant identity must be derived from a trusted authenticated context and enforced server-side. A caller-supplied tenant ID, hostname, URL path, or request header alone is not an authorization boundary.

Multi-tenant hosting is deferred. Do not add nullable tenant_id columns or partially enforce tenant filters to the independent-installation model. When this mode is implemented, it must have a separate ADR, migration plan, threat model, and cross-tenant isolation acceptance tests.

### 6. Upgrade and distribution

All customer installations run versioned Framework releases and apply forward-only Flyway migrations locally. Customer-specific configuration and secrets stay outside the application artifact and source repository. A customer upgrade must not import another installation's database records or credentials.

## Consequences

- Customer A and customer B can run the same Framework version and can independently use identical local client IDs without conflict.
- An installation backup/restore preserves that installation's identity boundary; cloning a production database to create a second customer installation requires rotating installation secrets and changing issuer/public URL configuration before exposure.
- Independent deployment is supported as the baseline. Shared multi-tenant hosting remains an explicit future capability, not an accidental side effect.
