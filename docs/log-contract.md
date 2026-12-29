# Backend security-log input contract

Sources: `backend/docs/audit-event-design.md` and the actual Backend `RequestLoggingFilter`, `SecurityConfig`, and `AuthFacade`. The `zetty.security` logger writes line-delimited JSON. Alloy sends those lines to Loki with `stream="security"`. Application operations and Nginx access logs use separate streams.

| Field | Worker interpretation |
|---|---|
| `eventId` | UUID of one security event; deduplication and conflict-check key |
| `request_id` | Spring request UUID; correlates `HTTP_ACCESS` with `LOGIN`, `ACCESS_DENIED`, and other internal events |
| `auditSessionKey` | Analysis UUID generated for a login session; not an authentication cookie and null before authentication |
| `@timestamp`, `occurredAt` | Log write time and internal event time; preserve both for ordering and delay analysis |
| `eventType` | `HTTP_ACCESS`, `LOGIN`, `LOGOUT`, `PASSWORD_CHANGE`, `SESSION_INVALIDATION`, `SESSION_EXPIRED`, `ACCESS_DENIED`, `CSRF_REJECTED` |
| `actorKey`, `actorRole` | Pseudonymous actor and authenticated role; may be null on a login request's `HTTP_ACCESS` event |
| `method`, `uriPattern`, `status`, `durationMs` | HTTP method, route template, response status, and Backend processing duration |
| `resourceKey` | Pseudonymous key for an application public UUID; it does not reveal the original UUID or number of customers |
| `outcome`, `reason` | Result and reason of an internal security event; use `status` for HTTP access |

Count **one `HTTP_ACCESS` event per HTTP request**. Other events with the same `request_id` add context and do not increase the request count. Equal `eventId` values with different content are conflicts, not updates. Do not merge events with `auditSessionKey=null` into a fabricated shared session. Missing values are unknown, not zero or normal.

The Nginx `request_id` matches the Spring response's `X-Request-ID`; `edge_request_id` is Nginx's own ID. Correlating the two streams must not double-count one request. The currently observed `peer_ip=172.20.0.1` is a Docker-hop address, not a verified client IP.

Never send cookies, passwords, email addresses, raw URLs or bodies, loan amounts, protected values, original session or application IDs, or scenario labels to the model. The model payload contains only bounded aggregates such as role, route counts, distinct pseudonymous-target **count**, denial rate, and request intervals.
