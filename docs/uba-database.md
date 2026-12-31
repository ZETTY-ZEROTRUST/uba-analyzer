# UBA PostgreSQL · 분석 테이블 3개

![UBA PostgreSQL 물리 ERD](architecture/uba.png)

[PlantUML 원본](architecture/uba.puml) · [기본 스키마](../db/ddl/schema.sql)

| 역할 | 테이블 | 한 행의 의미 |
| --- | --- | --- |
| 현황 C | `analysis_jobs` | 단기 또는 일일 분석 작업. 현재 상태, 판정, 입력 스냅샷, 시도 횟수, 재시도 시각, 선점 기한을 보관한다. |
| 상세 D | `analysis_inputs` | 작업과 보안 이벤트의 연결. PK는 `(job_id, event_id)`이며, `CURRENT` 이벤트 ID는 작업 전체에서 부분 고유하다. |
| 이력 H | `analysis_job_history` | 생성과 상태 전환에 따른 결과 스냅샷. 작업 FK, 전환 이름, 스키마 버전, 시각 및 사유를 저장한다. |

단기 작업은 집계에 사용된 이벤트를 `CURRENT`로 등록하고 최초 이력과 함께 저장한다. 일일 작업은 이미 저장된 단기 스냅샷을 읽어 작업과 최초 이력을 추가한다. 일일 작업의 원본 이벤트 참조를 다시 입력 테이블에 복제하지 않는다. 작업에는 입력 참조가 0개 이상일 수 있다.

`input_snapshot.modelPayload`는 모델에 보낼 집계이고, `input_snapshot.localReferences`는 내부 관제용 매핑이다. `snapshot_json`은 상태 변경 이후의 현황을 기록한다. 현재 상태는 `analysis_jobs`에서 직접 조회한다. `event_id`는 Loki 보안 로그의 논리 식별자다. Loki 보관 기간이 지나면 DB의 입력 참조만으로 원본 이벤트를 복구할 수 없다.

| 전환 | 현황에 기록하는 값 | 이력 이벤트 |
| --- | --- | --- |
| 등록 | `PENDING`, 시도 0 | `CREATED` |
| 선점 | `PROCESSING`, 시도 증가, `lease_expires_at` | `CLAIMED` |
| 재예약 | `RETRY_WAIT`, `retry_at`, 선점 해제 | `RETRY_SCHEDULED` |
| 판정 저장 | `COMPLETED`, `verdict`, `finished_at`, 선점 해제 | `COMPLETED` |
| 실패 종료 | `FAILED`, `finished_at`, 선점 해제 | `FAILED` |

현재 시도 번호와 이력으로 호출 진행 상태를 추적한다. 선점이 지난 결과나 이전 시도의 결과는 저장 전에 거른다. 일일 작업은 관측일 기준 부분 고유 인덱스와 트랜잭션 잠금으로 중복 생성을 억제한다.

전용 분석 DB에 SQL을 수동 적용한다. 새 DB는 기본 스키마를 사용하고, 기존 DB에 일일 작업 제약을 추가할 때는 [001_unique_daily_review_date.sql](../db/migrations/001_unique_daily_review_date.sql)을 확인한다. JPA 시작 설정은 `validate`다. [Worker 트랜잭션 설명](worker-design.md)
