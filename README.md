# travel-service

## 1. Purpose and responsibility

The **Travel** Product: turn "Rome in May" into a plan.

- Trip goals (city, country, month, optional start date, nights, travellers, plane or car) with a rough cost: flights, rooms, food from a per-country table; by car fuel, road charges and ferries along the real route (openrouteservice). Always orientational.
- When each goal is affordable, funding goals in the person's own order from what Finance says is left per month; "you can afford Rome now — go now?".
- Shared goals: invite by email; every contribution moves the shared progress, each person's share stays private.
- Nudges: time to book (3 months before by default), the weather a week before (Open-Meteo), a change of the monthly budget by more than 10%; best month by climate.

## 2. Repository classification

**Service/API** (`REP-CLS-01`).

## 3. Technology/runtime prerequisites

Java 25, Spring Boot 4.2, Gradle (wrapper), PostgreSQL 18+, RabbitMQ 4. Docker for tests and the image.

## 4. Local setup

```
./gradlew build
```

## 5. How to run the primary workload

```
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/travel SPRING_DATASOURCE_USERNAME=travel SPRING_DATASOURCE_PASSWORD=... \
SPRING_RABBITMQ_HOST=localhost SPRING_RABBITMQ_USERNAME=travel SPRING_RABBITMQ_PASSWORD=... \
SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI=... SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI=... \
SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_AUDIENCES=platform-web \
IDENTITY_SERVICE_URL=http://localhost:8081 FINANCE_SERVICE_URL=http://localhost:8082 ORS_KEY=... \
./gradlew bootRun
```

## 6. Canonical commands

| Command | Status |
|---|---|
| `setup` | `./gradlew build -x test` |
| `run` | `./gradlew bootRun` |
| `lint` | N/A — compiler warnings only |
| `test` | `./gradlew test` (needs Docker) |
| `build` | `./gradlew bootJar` |
| `package` | `docker build -t travel-service .` |
| `validate` | `./gradlew build` |

## 7. Configuration contract

Environment only: `SPRING_DATASOURCE_*`, `SPRING_RABBITMQ_*`, `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_*`; `IDENTITY_SERVICE_URL`, `FINANCE_SERVICE_URL`; `ORS_KEY` (openrouteservice, optional — without it car trips use the straight line × 1.3), `ORS_URL` (default `https://api.heigit.org/openrouteservice`); Open-Meteo URLs (`GEOCODE_URL`, `FORECAST_URL`, `CLIMATE_URL`) default to the public free endpoints.

## 8. Main system boundaries and owned interfaces

| Endpoint | Answer |
|---|---|
| `GET /countries` | the per-country table (orientational) |
| `GET /goals` | `{leftPerMonth, goals, invitations, goNow}`; each goal with `cost` (breakdown), `saved`, `mine`, `months`, `now`, `owner`, `members`, `bestMonth` |
| `POST /goals`, `PUT`/`DELETE /goals/{id}` | create; change (owner); delete (owner) or leave (member) |
| `PUT /goals/order` `{ids}` | the person's own order |
| `POST /goals/{id}/contributions` `{amount}` | money put aside |
| `PUT /goals/{id}/tickets` `{amount}` | real ticket price replaces the flight estimate (owner) |
| `POST /goals/{id}/invitations` `{email}` | 202 always |
| `POST /invitations/{id}/accept` \| `/decline` | for the person whose email it is |

Events (ADR-023): publishes `travel.nudge.ready.v1` through the outbox; consumes `identity.deleted.v1` (queue `travel.identity-deleted`). Reached through `api-gateway` (`/api/travel/**`). Owns the `travel` database.

## 9. Relevant architecture / ADR documentation

ADR-020 (zero-cost data, orientational estimates), ADR-022 (nudges), ADR-023 (events); ADR-010 (derived values only from Finance).

## 10. Deployment or publication entry point

CI tests, scans (Trivy) and pushes `ghcr.io/travel-lifestyle-platform/travel-service:<sha>` on `main`; JDK 25 AOT cache in the image.

## 11. Operational/runbook entry point

`platform-infrastructure/docs/runbooks/`. openrouteservice free plan: ~2000 routes/day; estimates are cached per goal for 30 days.

## 12. Known repository-specific standards and deviations

None. Next: E12 replaces the rough table with gathered averages and compares weather sources.
