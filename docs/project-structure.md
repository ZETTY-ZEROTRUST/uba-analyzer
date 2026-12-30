# UBA package structure

This is the approved target layout. Existing runtime code consists of the application bootstrap, SecurityEvent, and a partial LokiLogExtractor. Package markers reserve future areas without pretending to implement them.

| Package | Target classes | Responsibility |
|---|---|---|
| config | UbaProperties, WorkerConfig | Typed settings, bounded execution and client configuration |
| model/dto | SecurityEvent, NginxAccessEvent, SessionActivity, AnalysisResult | Transport and aggregation records |
| model/entity | AnalysisJob, AnalysisInput, AnalysisAttempt, AnalysisJobHistory | JPA mappings for the four tables |
| pipeline/security | SecurityPipelineRunner, LokiLogExtractor, SessionActivityTransformer | Coordinate extraction, pure-Java aggregation and job creation |
| repository | AnalysisJobRepository, AnalysisInputRepository, AnalysisAttemptRepository, AnalysisJobHistoryRepository | Spring Data JPA creation, claims, transitions and four-table persistence |
| worker | AnalysisWorker | Claim jobs, call model outside transactions, validate and commit results, emit detection logs |
| client | DecisionModelClient | Cloud API transport and response mapping |
| scheduler | UbaScheduler | Reconciliation, dispatch and expired-lease recovery triggers |

Transformer code has no database or network dependency. Repository replaces the ETL example's Loader and owns persistence. Runner coordinates ingestion; Worker coordinates durable analysis. Avoid empty implementation classes and extra notification abstractions.

Use one UBA DataSource with Spring Boot auto-configuration. Source data comes from Loki, so no SourceDbConfig is required. Keep DDL in db/ddl/schema.sql and apply it manually; Flyway and startup SQL initialization are disabled. Backend PostgreSQL and Redis are outside this worker's access boundary.

The application is non-web. Existing RestClient and Jackson dependencies are retained during this layout-only change. Removing starter-web requires deliberately retaining spring-web or migrating the client to Java HttpClient, and verifying JSON configuration. Startup time and memory savings must be measured.

Tests will mirror pipeline/security, repository and worker. Pure Java tests cover aggregation; disposable PostgreSQL tests cover uniqueness, rollback, concurrent claims and stale completion; mocked HTTP tests cover provider failures and retries. No tests or completed implementations are implied by this target list.

## JPA implementation boundary

Repositories extend JpaRepository<Entity, IdType>. Preserve the single-module Worker layout. Backend uses a domain port and infrastructure JPA adapter; those extra layers are not required by this small Worker. Use protected no-argument constructors, explicit columns, and behavior methods as in Backend entities. Entity implementations are a review step after this layout change. The build still retains its current JDBC starter until Entity implementation adds starter-data-jpa.

Use GenerationType.UUID for jobs and attempts without preassigning IDs, IDENTITY for history, and EmbeddedId for the input job/event composite key. Do not add blanket cascade ALL or parent collections. Initially retain scalar jobId references and explicitly save children in the same transaction. SQL retains physical foreign keys and partial indexes. Use Hibernate JSON mapping for history jsonb.

Configure ddl-auto=validate and open-in-view=false when JPA is enabled. Validation does not prove CHECK constraints, partial indexes or all foreign keys. Keep SQL as schema authority and never use create/update against the real database. Use native PostgreSQL SKIP LOCKED queries for claims, inside short transactional methods invoked through Spring proxies. Flush attempt insertion before assigning the active pointer because its composite FK is immediate. Guard completion under a row lock or equivalent conditional update. Never hold a transaction across model HTTP calls.
