# ZETTY UBA Analyzer

A separate **Java 21 and Spring Boot worker** for the ZETTY loan-service security exercise. The Backend writes structured security JSON logs; Alloy ships them to Loki. This worker reads those events, aggregates behavior by login session, and stores analysis jobs in a dedicated UBA PostgreSQL database. The target cloud-model integration stores verdicts and call attempts, then emits UBA WARN detection logs through Alloy and Loki for Grafana Alerting. The worker does not access the Backend business database or Redis and does not keep a user request open while a model responds.

## Current implementation status

- Local `develop` replaces the former Python, Elasticsearch, seven-factor, and Slack implementation. The `main` and remote branches have not been changed.
- The Gradle/Java bootstrap and a partial Loki `query_range` client exist. **Session aggregation, job persistence, WebSocket tailing, and cloud-model calls are not complete.** No end-to-end detection result is claimed.
- The provider and model are not selected by the [Backend monitoring design](../backend/docs/monitoring-design.md). The removed repository's Claude settings are not inherited.

## Design references

- [Approved package structure](docs/project-structure.md): package responsibilities and implementation status.

- [Security-log contract](docs/log-contract.md): fields, request and session IDs, missing values, and pseudonymization.
- [Ingestion and worker flow](docs/worker-design.md): Loki reads, windows, deduplication, cloud calls, recovery, and measurement.
- [Four-table UBA PostgreSQL design](docs/uba-database.md): current state, details, history, and transitions.
- [Four scenarios and normal controls](docs/scenarios.md): observable signals and present limits.
- [Rendered C4 architecture](docs/architecture/README.md): system context, containers, and worker components.
- [Repository agent instructions](AGENTS.md): Backend conventions adapted to this worker.

The Backend owns business APIs and security-log production. This repository owns ingestion, aggregation, and analysis jobs. The local infrastructure source of truth is `zero-trust-architecture/zero-trust-architecture/compose/`.
