# Backend 보안 로그와 UBA 판정 로그 계약

Backend의 `zetty.security`가 기록한 한 줄 JSON을 Alloy가 Loki에 적재한다. UBA는 `{service="zetty-backend",stream="security"}`만 구독한다. Nginx의 접근 스트림은 관제에서 요청을 대조할 때 사용할 수 있다. [Backend 보안 로그 규격](https://github.com/ZETTY-ZEROTRUST/backend/blob/develop/docs/audit-event-design.md)

| 필드 | Worker의 사용 방식 |
| --- | --- |
| `eventId` | 한 사건의 UUID. 5초 창에서 중복 카운트를 방지하고 DB의 CURRENT 입력 고유성에 사용한다. |
| `request_id` | 한 HTTP 요청에 속한 사건을 관제에서 대조할 때 사용하는 UUID. Nginx는 Backend 응답의 `X-Request-ID`를 기록한다. |
| `auditSessionKey` | 로그인마다 생성하는 분석용 UUID. 인증된 세션의 창을 구분한다. |
| `@timestamp` | 보안 로그의 기록 시각. 없으면 Loki 엔트리 시각을 사용한다. 실제 창 경계는 Worker의 메시지 수신 시각으로 잡는다. |
| `eventType`, `outcome`, `reason`, `loginKey` | `HTTP_ACCESS`만 요청량으로 세고, `LOGIN`은 실패·성공 및 가명 로그인 키로 로그인 문맥을 연결한다. |
| `actorRole`, `actorKey`, `actorUserId` | 인증 역할과 주체. 역할은 모델 입력에 사용하며 주체 관련 식별자는 로컬 참조·검증에 사용한다. |
| `uriPattern`, `status`, `resourceKey` | 경로별 횟수, 응답 코드별 횟수, 서로 다른 가명 자원의 개수를 집계한다. |
| `observedPeerKey`, `forwardedClaimKey` | 각각 연결 상대 주소와 전달 헤더 주장값을 가명화한 키. 모델에는 서로 다른 값의 개수만 전달한다. |
| `observedPeerIp`, `forwardedClaim` | 관제용 로컬 참조 및 탐지 WARN에 남기는 대표 관측값. 전자는 Docker 경유 주소일 수 있고 후자는 클라이언트의 주장이다. |

로그인 요청의 `HTTP_ACCESS`에는 진입 시점의 인증 상태가 담긴다. 성공으로 발급된 분석 세션은 `LOGIN` 사건에서 확인한다. 분석용 세션 키가 없는 접근은 세션 집계에서 제외한다. 누락 필드의 `null`은 미관측으로 해석한다. 창 안의 중복 ID에서는 후속 항목을 다시 세지 않으며, 별도 내용 충돌 탐지 결과로 해석하지 않는다.

Jev에는 요청이나 응답 전문, 인증정보, 원본 세션·자원 ID, 개인 식별정보, 평가 정답을 보내지 않는다. 404는 대상 부재와 소유권 거부를 모두 나타낼 수 있고 200은 서버 응답 관측값이다.

| 출력 스트림 | 파일과 내용 |
| --- | --- |
| `zetty-uba/operations` | `zetty-operations.log`. 작업 진행, 저장된 판정의 INFO, 연결 중단·오류 등 운영 로그. |
| `zetty-uba/detection` | `zetty-detection.log`. DB에 반영된 의심 세션별 `ANOMALY_DETECTED` WARN. |

탐지 WARN에는 `jobId`, `jobKind`, `sessionRef`, `verdict`, `model`과 관제용 `userId`, `auditSessionKey`, `observedPeerIp`, `forwardedClaimSample`을 기록한다. 값이 없는 내부 참조는 `unavailable`로 표시한다. 이 출력도 원문 금융정보 없이 내부 권한 범위에서 사용한다.
