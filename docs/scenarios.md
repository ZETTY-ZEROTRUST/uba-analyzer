# Evaluation scenarios and observation limits

Source of truth: the four synthetic scenarios in `attack-simulation/README.md`. Scenario IDs and ground-truth labels are evaluation data and are excluded from model input.

| Scenario | Suspicious behavior | Observable signals | Normal control and limit |
|---|---|---|---|
| 1 | Increased login attempts followed by concentrated application views from a successful session | `LOGIN` success/failure, then view order and spacing within the successful session | Mistyped password followed by normal login; compare own-application views. Failed attempts have no verified session key. |
| 2 | Repeated access to another person's application | Detail requests, 404 responses, distinct `resourceKey` count, retry intervals | A stale tab or bookmark after switching accounts. A 404 alone cannot distinguish nonownership from a missing resource. |
| 3 | Repeated ADMIN access to protected information | `actorRole=ADMIN`, protected route count, spacing, distinct pseudonymous-target count, response status | Legitimate concentrated review. HTTP 200 does not prove the amount of data received or exfiltrated. |
| 4 | Apparent source-IP changes within one login session | Correlate Nginx and Spring entries by `request_id` | Current Docker `peer_ip` is not a verified originating client IP, so this scenario is **unevaluated**. |

Compare suspicious and normal flows with matched request volume, routes, and denial counts. Include fast legitimate activity and slow suspicious activity. If observations are indistinguishable, return insufficient evidence. This worker does not directly block access.
