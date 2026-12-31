# ZETTY UBA Analyzer

정책금융 Backend의 보안 로그를 세션별로 집계하고 사람이 검토할 이상 징후를 찾는 Java 21·Spring Boot Worker다. Loki의 WebSocket, 별도 PostgreSQL과 선택적으로 활성화하는 TypeSafe Jev를 사용한다.

![UBA Analyzer C2 실행 구조](docs/architecture/c2-containers.png)

## 처리 흐름

| 단계 | 현재 구현 |
| --- | --- |
| 수집 | Alloy가 적재한 Backend 보안 로그를 Loki `/tail`에서 구독하고, 크기와 개수가 제한된 메모리 큐에서 처리한다. |
| 단기 집계 | 인증 세션별로 첫 HTTP 접근 수신부터 5초를 묶어 요청량, 상세 404, 보호정보 조회, 로그인 문맥, 주소 종류 수를 계산한다. |
| 일일 집계 | 기능을 활성화하면 전일 KST의 단기 스냅샷에서 최대 24개 세션을 뽑아 일일 검토 작업을 등록한다. |
| 분석 | PostgreSQL에서 작업을 선점하고 트랜잭션 밖에서 최소 행동 집계와 질문을 Jev에 전달한다. 단기 질문은 실험에서 선택한 L2를 사용한다. |
| 관제 | 판정을 DB에 저장하고 운영 로그를 남긴다. 의심 세션에는 전용 WARN을 기록해 Alloy·Loki·Grafana의 알림 평가로 연결한다. |

Backend는 인증·인가와 업무 DB를 소유한다. UBA는 자체 분석 DB에서 작업과 이력을 읽고 쓰며, 모델 판정은 관제 검토에 쓰인다. Jev로 보내는 집계와, 내부 관제 추적에 쓰는 `localReferences`는 스냅샷에서 분리한다. [입출력 로그 계약](docs/log-contract.md)

## 개발 환경

JDK 21과 저장소의 Gradle Wrapper를 사용한다. Gradle 모듈 하나가 백그라운드 앱 하나를 패키징한다.

```bash
bash gradlew bootJar
```

Dockerfile은 `build/libs/zetty-uba.jar`를 실행한다. Compose는 인프라 저장소의 `compose/monitoring/uba.compose.yaml`에서 관리한다. 분석 DB를 새로 구성할 때 [기본 스키마](db/ddl/schema.sql)를 적용하고, 기존 분석 DB에서 일일 검토를 활성화할 때 [일일 작업 고유 인덱스 마이그레이션](db/migrations/001_unique_daily_review_date.sql) 적용 여부를 확인한다. [Compose 실행 문서](https://github.com/ZETTY-ZEROTRUST/zero-trust-architecture/blob/develop/compose/README.md)

| 환경변수 | 용도 |
| --- | --- |
| `UBA_DB_URL`, `UBA_DB_USER`, `UBA_DB_PASSWORD` | 전용 분석 DB의 JDBC 연결 |
| `UBA_LOKI_URL` | `http` 또는 `https`로 지정하는 Loki 주소 |
| `UBA_JEV_ENABLED`, `TYPESAFE_API_KEY` | 외부 판정 활성화와 API 키. 판정은 기본 비활성화다. |
| `UBA_JEV_PARALLELISM`, `UBA_JEV_MODEL` | 판정 스레드 수와 요청 모델. 앱 기본 스레드는 3개이며 개발 Compose 기본은 1개다. |
| `UBA_DAILY_ENABLED`, `UBA_DAILY_CRON` | 일일 집계 활성화와 실행 일정. 기본 비활성화, 시간대는 Asia/Seoul이다. |
| `UBA_OPERATIONS_LOG_FILE`, `UBA_DETECTION_LOG_FILE` | 운영·탐지 JSON 로그 위치 |

## 검증 범위

고정 단기 입력 8개로 프롬프트 4개를 비교해 실제 Jev 응답 32건을 기록했다. 입력은 개발 로그 재집계 7개와 합성 1개다. 이 비교는 평가 스크립트에서 API를 직접 호출했으며, Docker Worker의 기동과 DB 연결은 별도로 확인했다. [평가 결과와 해석](docs/prompt-sensitivity-evaluation.md)

## 설계 문서

| 주제 | 문서 |
| --- | --- |
| 아키텍처 | [C1 시스템 컨텍스트 · C2 컨테이너 · C3 컴포넌트 · C4 코드 · 판정 시퀀스](docs/architecture/README.md) |
| 코드 구조 | [Gradle 프로젝트와 패키지](docs/project-structure.md) |
| 작업 처리 | [ETL과 비동기 분석 Worker](docs/worker-design.md) |
| PostgreSQL | [분석 테이블 3개와 상태 전환](docs/uba-database.md) |
| 관측과 평가 | [로그 계약](docs/log-contract.md) · [시나리오와 관측 한계](docs/scenarios.md) · [프롬프트 평가](docs/prompt-sensitivity-evaluation.md) |
| 저장소 지침 | [AGENTS.md](AGENTS.md) |

[Backend](https://github.com/ZETTY-ZEROTRUST/backend/tree/develop) · [인프라와 모니터링](https://github.com/ZETTY-ZEROTRUST/zero-trust-architecture/tree/develop)
