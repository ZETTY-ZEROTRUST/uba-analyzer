# Security log ETL and asynchronous analysis

## Extract

LokiTailClient subscribes to the Backend security stream using WebSocket /tail. LokiMessageQueue caps a message at 64 Ki characters and buffers up to 64 messages. SecurityLogExtractor decodes the Loki envelope and the JSON line inside each entry. It retains the occurrence time from the security event when available. The current pipeline does not backfill on startup or reconnect. Queue overflow, disconnects, dropped entries and parse errors can discard open windows. A separate Nginx subscription and request_id correlation are planned.

## Transform

SecurityEtlRunner drains the queue and passes authenticated HTTP_ACCESS events to SessionWindowTransformer. The first received event starts a fixed five-second window. Later events do not extend it. The default runner tick is 200 ms. There are at most 512 open windows, with at most 128 event IDs per window. Duplicate event IDs in one window do not increase counts. A window that exceeds its event limit or mixes roles or actor keys is discarded. Outputs are SessionWindowSummary objects containing role, counts, event references and local session identifiers. The current prototype groups requests only; pre-authentication context and scenario-specific aggregates remain planned.

## Load and execute

AnalysisJobLoader creates one PENDING row and commits it with input references and initial history. input_snapshot keeps the model payload and local reference mappings. A database unique index protects CURRENT event ownership. There is no mixed-window reaggregation or retry on a failed load.

AnalysisWorker defaults to three threads when enabled. Each thread claims a short-window job with FOR UPDATE SKIP LOCKED in a short transaction, then calls TypeSafe Jev outside that transaction. Completion checks attempt_count and lease expiry. The model request contains only modelPayload. Valid answers are CONSISTENT_WITH_NORMAL, SUSPICIOUS and INSUFFICIENT_EVIDENCE. Transient failures can retry up to twice. A provider timeout can still result in a duplicate external call. Jev is disabled by default; enable it with UBA_JEV_ENABLED and provide TYPESAFE_API_KEY in the environment.

## Planned daily analysis and alerting

Create one daily job per KST observation date from completed ETL input snapshots, independent of the short-window verdict. Use only one reading of each source job, distinguish daily from short-window work, and guard per-date registration. The daily model payload should summarize the four scenarios without externalizing raw identifiers. Preserve links to source jobs for review. Daily job creation and execution are not implemented.

After a suspicious verdict is committed, the target pipeline emits a structured WARN event for Alloy, Loki and Grafana. Current Worker logs a committed verdict at INFO; detection file delivery and alert evaluation are planned. Publication after commit has a crash gap. No Backend enforcement is in scope for this milestone.

Measure ingest and decision latency, queue wait, model calls, token usage, missed coverage and detection quality separately. Do not infer end-to-end behavior from compilation.
