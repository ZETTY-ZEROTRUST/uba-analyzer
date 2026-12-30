# UBA package structure

The Java 21 Spring Boot worker is a single Gradle project. SecurityEtlRunner coordinates extraction, transformation and loading. Model execution consumes stored jobs independently.

| Package | Classes | Responsibility |
|---|---|---|
| `etl.extract` | LokiTailClient, LokiMessageQueue, SecurityLogExtractor | Subscribe to Loki, buffer bounded WebSocket messages and decode security events |
| `etl.transform` | SessionWindowTransformer, SessionActivityWindow | Maintain bounded five-second windows keyed by auditSessionKey, deduplicate within a window and produce summaries |
| `etl.load` | AnalysisJobLoader | Commit pending job, input references and initial history in one JPA transaction |
| `model.dto` | SecurityLogEvent, SessionWindowSummary | Contracts shared by ETL stages |
| `model.entity`, `repository` | AnalysisJob, AnalysisInput, AnalysisJobHistory and their repositories | Three-table JPA persistence |
| `worker` | AnalysisWorker, AnalysisJobExecutionService | Claim work, call Jev outside the transaction and commit guarded results |
| `client` | JevClient | TypeSafe request, response validation and timeout handling |

Keep the manually applied schema at db/ddl/schema.sql. The worker runs without a web server, uses one UBA data source and validates the existing schema at startup. The repository does not reserve empty config or scheduler packages. The runner schedules ETL and the analysis worker owns its bounded executor.

Current execution is limited to the short-window pipeline. Daily scheduling, Nginx correlation and WARN alert delivery remain planned. Compilation does not establish runtime interoperability.
