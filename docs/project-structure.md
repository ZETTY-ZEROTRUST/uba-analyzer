# UBA 패키지 구조

Java 21·Spring Boot로 실행하는 단일 Gradle 프로젝트다. 진입점은 `UbaWorkerApplication`이며, `spring.main.web-application-type: none` 설정으로 웹 서버 없이 실행한다.

| 패키지 | 주요 클래스 | 책임 |
| --- | --- | --- |
| `etl` | `SecurityEtlRunner` | 수신 큐를 비우고, 파싱·집계·마감된 작업 저장을 조율한다. |
| `etl.extract` | `LokiTailClient`, `LokiMessageQueue`, `SecurityLogExtractor` | WebSocket 연결, 제한된 메시지 버퍼, JSON 파싱을 담당한다. |
| `etl.transform` | `SessionWindowTransformer`, `SessionActivityWindow` | 로그인 문맥과 인증 세션별 5초 창을 관리하고 집계를 만든다. |
| `etl.load` | `AnalysisJobLoader` | 단기 작업, 이벤트 참조, 최초 이력을 저장한다. |
| `daily` | `DailyReviewScheduler`, `DailyReviewJobLoader` | 전일 단기 스냅샷을 집계해 일일 검토 작업을 등록한다. |
| `model.dto`, `model.entity`, `repository` | `SecurityLogEvent`, `SessionWindowSummary`, `AnalysisJob`, `AnalysisInput`, `AnalysisJobHistory` 및 저장소 인터페이스 | ETL 교환 타입과 PostgreSQL의 3개 테이블을 표현한다. |
| `worker` | `AnalysisWorker`, `AnalysisJobExecutionService` | 저장된 작업을 선점하고, 판정 결과를 실행 시도에 맞게 반영한다. |
| `client` | `JevClient` | 단기·일일 질문 생성, HTTPS 요청, 응답 검증을 담당한다. |

`src/main/resources/`에는 앱 설정, 단기 L2 질문, 운영·탐지 Logback 설정이 있다. `db/`는 수동 적용하는 DDL과 마이그레이션, `evaluation/`은 고정 입력과 판정 결과를 다루는 별도 평가 스크립트를 담는다. 실행 Worker는 자체 PostgreSQL만 사용하고 시작 시 스키마를 검증한다.

[C3 컴포넌트와 C4 코드](architecture/README.md) · [Worker 처리 흐름](worker-design.md)
