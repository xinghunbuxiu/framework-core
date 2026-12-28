# ADR-0170: HUMAN 交互登录验证码归属 Auth

- Status: Accepted
- Date: 2026-12-25
- Decision owners: Framework Core
- Relates to: HUMAN credential login, V128

## Decision

1. Framework Core Auth owns the CAPTCHA challenge lifecycle. Studio only requests a challenge and forwards the user answer.
2. Challenges are one-time records with a five-minute expiry, bounded failed attempts, consumed timestamp, and SHA-256 answer hash. Plaintext answers are never persisted.
3. The challenge repository uses generated jOOQ Table/Record types produced from Flyway V128. No handwritten schema mirror or raw SQL is introduced.
4. A failed answer returns the same generic unauthorized response as other login failures. A successful answer is consumed before password authentication proceeds.
5. All interactive token, browser JSON, and browser form login paths use one orchestration boundary; direct password authentication remains available only for non-interactive internal flows.
6. Challenge issuance is bounded per Core instance and expired operational rows are deleted by a bounded scheduled cleanup. CAPTCHA rows are not audit records.

## Consequences

- Interactive Studio login is protected by a Framework-owned challenge without duplicating authentication policy in Studio.
- Non-interactive Framework credential flows remain separate from the interactive challenge contract.
- Browser login renders a fresh challenge after each rejected attempt, and CAPTCHA responses are marked `no-store`.
