# CLAUDE.md

Purpose: the **Travel** Product — trip goals with rough orientational estimates (plane or car), when each is affordable from Finance's "left per month", the person's own order and "go now?", shared goals by email invitation, booking and weather nudges.

Classification: Service/API (`REP-CLS-01`). Java 25 + Spring Boot (ADR-002).

Canonical commands: `./gradlew bootRun`, `./gradlew test`, `./gradlew build`; `docker build -t travel-service .`. Tests need Docker (Testcontainers: Postgres + RabbitMQ).

Governed by: `000_ENGINEERING_PLAYBOOK.md`, `020_REPOSITORY_STANDARD.md`; platform ADRs (ADR-010, ADR-012, ADR-016) and the project's ADR-020, ADR-022, ADR-023.

Constraints and hazards:

- Public repository — never commit secrets (the openrouteservice key lives only in the `travel-ors` Secret), internal hostnames or IPs.
- Every statement is scoped by membership (`travel.member`); a goal one is not in looks like a missing one (404).
- From Finance only the derived "left per month" (ADR-010), asked with the person's own token; never income.
- Invitations: always the same answer whatever the email (ADR-016: no account disclosure); emails are kept only until answered or 30 days.
- Contributions are private: show only the combined progress and the person's own share.
- All prices are orientational (ADR-020); the per-country table is a rough seed (`V1__travel.sql`) until E12 refreshes it.
- Nudges only through the outbox (`nudge.ready`, ADR-022/023); they suggest, never act.
