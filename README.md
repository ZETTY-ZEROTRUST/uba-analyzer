# ZETTY UBA Analyzer

Java 21 and Spring Boot worker for the ZETTY security exercise. It reads Backend security logs from Loki WebSocket, groups them into bounded five-second session windows, and saves jobs in a dedicated PostgreSQL database. An optional analysis worker runs TypeSafe Jev outside database transactions. It uses only minimized behavioral features.

## Status

- The short-window ETL, three-table JPA storage, and parallel Jev client are implemented and have been compiled. End-to-end runtime validation remains pending.
- Loki backfill is outside the current scope. Nginx correlation, daily analysis, and dedicated WARN alerts remain planned.
- The worker does not read Backend PostgreSQL or Redis.

## Design references

- [ETL package structure](docs/project-structure.md)
- [ETL and worker flow](docs/worker-design.md)
- [PostgreSQL schema](docs/uba-database.md)
- [Security-log contract](docs/log-contract.md)
- [Scenarios](docs/scenarios.md)
- [C4 diagrams](docs/architecture/README.md)
- [Repository agent instructions](AGENTS.md)
