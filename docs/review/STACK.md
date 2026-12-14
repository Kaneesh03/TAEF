# TAEF stack and verification

Working tree reviewed on 14 December 2026.

| Area | Code and dependencies | Role |
| --- | --- | --- |
| Build | Gradle 9.7.1 wrapper, Groovy DSL, local JDK 25, Java 21 source and target | Multi-module Java build |
| taef-core | com.taef.core.engine, model, learning and spi | State rules, scoring, decisions, retry policy, reconciliation and evidence interfaces |
| taef-server | TaefServerApplication, Spring Boot 3.3.2, Spring Web, Data JPA, PostgreSQL JDBC | API, security, participant registry, persistence, audit, recovery and example checkout on 8080 |
| taef-simulator | TaefSimulatorApplication and MultiPortConfig | Payment, inventory and order simulations on 8081, 8083 and 8084 |
| taef-dashboard | src/main.tsx and src/api.ts, React 19, TypeScript 5, Vite 6, Tailwind 4, Lucide | Independent monitoring UI on 8082 with session storage |
| Database | PostgreSQL with Supabase defaults, HikariCP, Flyway dependency | Transaction history, resources, evidence, trust and app configuration |
| Tests | JUnit Platform, Spring Boot Test, Testcontainers PostgreSQL | Default tests and separate database integration suite |

The README places the Nexa storefront outside this repository. The server includes an example ecommerce domain. Runtime participant adapters live under the server's evidence and participant packages. The root adapters directory contains tooling instructions.

## Configuration

Review taef-server/src/main/resources/application.yml. Set SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD and TAEF_ADMIN_MASTER_KEY for the intended environment. Flyway defaults off and Hibernate validates the schema. Confirm the applied migration history against docs/MIGRATIONS.md, supabase/migrations and the server's db/migration directory. The recovery worker and demo both default off. Check runtime overrides before presenting.

## Checks performed

Gradle offline test with forced task execution passed. The XML reports showed 105 core, 139 server and 25 simulator tests with zero failures, errors or skips. The dashboard npm typecheck passed. The default server test task excludes integration classes. Docker was unavailable on PATH, so 14 integration test classes were not run. Live PostgreSQL, external storefront, browser behavior and end-to-end remote recovery remain unverified.
