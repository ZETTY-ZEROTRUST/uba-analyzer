# ZETTY UBA Analyzer C4 아키텍처

| 뷰 | 내용 | 원본 · 렌더링 |
| --- | --- | --- |
| C1 시스템 컨텍스트 | Backend, 모니터링, UBA, 관제 담당자, TypeSafe Jev의 관계 | [PlantUML](c1-system-context.puml) · [PNG](c1-system-context.png) · [SVG](c1-system-context.svg) |
| C2 컨테이너 | Worker와 전용 PostgreSQL, Loki·Alloy·Grafana·Jev의 연결 경계 | [PlantUML](c2-containers.puml) · [PNG](c2-containers.png) · [SVG](c2-containers.svg) |
| C3 컴포넌트 | WebSocket 수집, ETL, 일일 작업 생성, 분석 실행과 판정 저장 | [PlantUML](c3-worker-components.puml) · [PNG](c3-worker-components.png) · [SVG](c3-worker-components.svg) |
| C4 코드 | 분석 작업을 선점하고 Jev 응답과 이력을 기록하는 Java 클래스·메서드 | [PlantUML](c4-analysis-execution-code.puml) · [PNG](c4-analysis-execution-code.png) · [SVG](c4-analysis-execution-code.svg) |
| 판정 시퀀스 | 선점 커밋, 트랜잭션 밖의 모델 호출, 상태 저장, WARN 수집과 알림 평가 | [PlantUML](analysis-flow.puml) · [PNG](analysis-flow.png) · [SVG](analysis-flow.svg) |
| 물리 ERD | 작업 현황, 이벤트 참조, 이력의 3개 테이블 | [PlantUML](uba.puml) · [PNG](uba.png) · [SVG](uba.svg) |

C3에서 단기 ETL과 일일 스케줄은 PostgreSQL에 각각 작업을 등록한다. C4는 등록된 작업을 공유 판정 Worker가 처리하는 부분을 확대한다. 모델과 DB 트랜잭션의 호출 시점을 비교하려면 판정 시퀀스를 함께 보면 된다.

그림에서 Jev와 일일 분석은 설정을 켰을 때 실행된다. Grafana 경보 규칙은 인프라 저장소가 관리하며, UBA의 DB 커밋과 별도 파일의 WARN 출력 사이에는 장애 시점에 따른 유실 가능성이 있다. [Worker 실행 범위](../worker-design.md)

## 렌더링

C1~C3는 PlantUML에 포함된 C4 라이브러리를 사용한다. C4는 클래스 다이어그램이고 판정 흐름은 시퀀스 다이어그램이다. PlantUML 1.2025.10과 `Malgun Gothic`이 인식되는 환경에서 UTF-8로 렌더링했다. 저장소 루트에서 실행한다.

```bash
java -jar /path/to/plantuml.jar -charset UTF-8 -failfast2 -tpng docs/architecture/*.puml
java -jar /path/to/plantuml.jar -charset UTF-8 -failfast2 -tsvg docs/architecture/*.puml
```
