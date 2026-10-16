# 에이전트 조건·연결·근거 조회 구현 순서

- 이슈: [APP-1159](https://linear.app/minswon/issue/APP-1159)
- spec: docs `docs/app-1159/agent-connected-queries:projects/PRO-56-인앱-에이전트-도구와-컨텍스트/spec/APP-1159/spec.md` @ `3b2450e`
- 프로젝트 브랜치: 없음. 레지스트리는 프로젝트 브랜치를 권하지만 현재 server AGENTS.md의 `dev` 기반 작업 지침을 우선한다.
- APP 브랜치: `feature/app-1159-agent-connected-queries` ← `dev @ 68f7a877`
- 병합: 로컬 검증과 변경 리뷰 후 APP → dev squash PR. 병합은 구현 검증 뒤 별도 마감 절차로 수행한다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 기존 `ProjectKnowledgeController`와 `InternalProjectAgentController`의 입력·응답은 유지한다. 별도 채팅 조회 Controller에 `@AgentRead`를 적용하고 request/response DTO에서 계약을 생성한다. 공용 docs의 owner/source 표는 server 생성물을 정본으로 둔다. |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 이슈의 초기 후보 수는 기본 정책이며 성능 실측이 아니다. 제한 전 원본 조건과 입력 순위 정렬을 적용하고 SQL 반환량·검사량·호출 수·응답량을 따로 측정한다. 기존 API 검사 자료를 재사용하고 대규모 합성 자료를 추가한다. |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 확인했나 | 기존 조회와 AI의 `knowledge_graph.py` 깊이 1 어댑터를 읽었다. 새 API 채택은 APP-1160이다. 새 Controller 의존 목은 `AbstractWebTest` 한 곳에 등록한다. 원본 테이블과 기존 암호화 포트를 재사용하며 새 그래프 저장소·전역 쓰기 revision은 만들지 않는다. |
| 되돌리기 | 복구 비용은 얼마인가 | 추가 API는 순수 읽기다. AI의 새 계약 사용을 중단하면 기존 호출로 돌아간다. 비소비형 커서는 서버 상태를 만들지 않는다. 원본 fingerprint 계산은 읽기 snapshot 안에서 수행한다. |
| 사람에게 물은 것 | spec 열린 질문에 답이 났나 | 사용자가 주제·명제·회의 간 관계와 근거 조회, AI 의미 정렬, 요청별 limit/설정 상한, 멱등성을 확인했다. chatbot %8 Codex와 후보 묶음/전체 검색, 경로/대상 필터, 전사 경계/내용 버전, 두 continuation의 차이를 합의했다. |

## 건드리는 것

| 파일·영역 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `core/.../agentcontext/application/dto/AgentQuery*.kt` | 신규 | 종류·소속·판을 구분하는 참조, 원본 조건, 정렬, 페이지·관계·근거·coverage 결과 |
| `core/.../agentcontext/application/AgentQuery*.kt` | 신규 | 요청 예산·범위·버전·비소비형 cursor 처리 Handler, 직접/후보·조건 검색·관계·전사 유스케이스와 DAO 포트 |
| `core/.../shared/infra/AgentQueryProperties.kt` · `src/main/resources/application.yml` | 설정 없음 | 기본값과 최대 반환·후보·홉·노드·관계·쿼리·시간·커서 크기·유효시간을 분리한 설정 |
| `core/.../project/application/ExpandProjectKnowledgeRelationsService.kt` | 승인 지식 BFS | 기존 동작을 유지하면서 새 경로에서 재사용할 순차 확장·방문 관리 부분을 Handler로 분리할 필요를 검토한다. 서비스 간 직접 호출은 추가하지 않는다. |
| `persistence/.../agentcontext/infra/persistence/AgentQueryDaoImpl.kt`와 SQL | 신규 | 원본 테이블의 제한 조회·정렬·typed ID 결합·목록 변경을 포함한 fingerprint. node·edge 조회는 범위를 먼저 걸고 페이지 한도를 DB에서 적용한다. |
| `persistence/build.gradle.kts` | JPA·Querydsl | 필요할 경우 이미 설치된 Spring JDBC를 직접 의존으로 선언해 조건별 원본 UNION 조회를 구현한다. 다른 하위 모듈 의존은 추가하지 않는다. |
| `api/.../agentcontext/presentation/api/InternalAgentQueryController.kt` · `dto/` | 신규 | 직접/후보 항목, 조건 검색, 관계 확장, 전체 전사 페이지 계약을 구분한다. 공통 응답과 기존 턴 가드를 사용한다. |
| 예외·전역 매핑·`AppErrorType` | 새 조회 오류 없음 | 잘못된 요청/커서, 원본 변경, 원본 부재·범위 거절, 조회 불가를 기존 응답 규약으로 매핑한다. |
| `api/src/test/.../InternalAgentQueryControllerDocsTest.kt` · `AbstractWebTest` | 신규 계약 없음 | 성공·검증·핵심 오류 스니펫과 서비스 목 등록 |
| `core/src/test/.../agentcontext/` | 신규 로직 없음 | 커서 재시도·조건 변경 거절·BFS 순환/합류/경로 보존 검사 |
| `src/test/.../agentcontext/` | 기존 컨텍스트 시험 | 실제 DB·HTTP로 권한·후보 정렬·페이지·버전 변경·전사 경계·근거/사람 참조 검사 |
| 공용 docs REST 미러 | 기존 계약 | `clean openapi3` 생성물의 신규 내부 계약 반영. 내부 전용 변경은 public client에 영향을 주지 않는지 확인한다. |

## 순서

### 1. 제한 조회의 공통 값과 원본 읽기

- 종류별 참조와 원본 조건·정렬·coverage 값을 정의한다. 관련성은 순서 있는 참조만 받는다.
- 범위는 프로젝트와 허용 노트 집합으로 표현하고, 현재 카드가 프로젝트의 모든 노트를 허용하는지 구분한다. 프로젝트 할 일 접근과 노트 원문 접근을 혼동하지 않는다.
- 원본 집합 fingerprint와 노드·관계의 제한 조회를 DAO에 추가한다. 승인 지식과 원본 명제, 소속·인용·의미 관계, 사용자·손님·화자 라벨을 구분한다.
- 기존 안건·명제·승인 지식·회의 간 연결 callback을 읽어 실제 소속과 출처를 연결한다. 새 관계는 추론하지 않는다.
- 검증: `./gradlew :core:compileKotlin :persistence:compileKotlin`과 신규 DAO 통합 검사.
- 되돌리기: 새 조회 포트·구현만 되돌린다. 원본 저장 방식은 바뀌지 않는다.

### 2. snapshot·비소비형 이어 읽기와 순차 확장

- 새 유스케이스는 `REPEATABLE_READ` 읽기 트랜잭션에서 원본 버전·검증·본문을 읽는다.
- 기존 `AgentScopeHandler`·`AgentApiAccessHandler`와 `TokenEncryptionPort`를 재사용한다. cursor는 주체·턴·카드·조건·정렬·입력 배열·한도·자료 버전과 결합한다.
- 목록에는 원본 조건 뒤 정렬·한도를 적용한다. 후보 조회에는 입력 순서를 유지하고 탈락한 후보 뒤까지 검사해 페이지를 채운다.
- BFS는 중단 홉·현재/다음 frontier·방문 노드·이미 반환한 관계·홉 내 위치를 보존한다. 탐색 경로 필터와 목표 필터를 분리한다. 관계를 중복 확장하지 않되 순환·합류 관계 자체는 응답에서 제거하지 않는다.
- 제한된 상태 크기나 누적 예산 때문에 이어갈 수 없으면 미확인 범위와 종료 이유를 표시한다. 페이지 완성 전 timeout은 cursor 진전 없이 실패한다.
- 전사는 최초 끝 순번 이하만 읽고 그 경계의 내용·화자·사람 변경을 검증한다. 새 경계 밖 발화는 기존 페이지를 무효화하지 않는다.
- 검증: `./gradlew :core:test --tests '*AgentQuery*'`와 신규 서비스 통합 검사.
- 되돌리기: 새 유스케이스·Handler를 되돌린다. cursor가 소비하는 DB 상태는 없다.

### 3. 추가 REST 계약과 실제 HTTP 흐름

- 기존 내부 경로를 바꾸지 않고 새 Controller·DTO를 추가한다. `requestedBy`·`turnId` 가드와 원본 소속 검사를 적용한다.
- 응답은 실제 자료 버전·입력 후보 위치·검사 범위·끝 순번·도달 깊이·잘림·종료 사유·cursor를 제공한다. 후보 묶음 소진을 전역 부재로 표시하지 않는다.
- 선택한 항목의 근거와 연결 자료는 별도 예산으로 읽고 중간 경로를 보존한다.
- 문서화 목은 공유 슬라이스에 등록하고, 핵심 입력 오류와 충돌 계약을 함께 생성한다.
- 검증: `./gradlew :api:test --tests '*InternalAgentQueryControllerDocsTest' :test --tests '*AgentQuery*'`.
- 되돌리기: 추가 Controller를 제거하면 기존 소비자만 남는다.

### 4. 대규모 자료·동시 변경·소비자 pair 검증

- 고차수·순환·합류·두 홉 뒤 목표를 가진 합성 자료로 이어 읽기와 경로 보존을 검사한다.
- 다른 사용자/턴/후보 배열/조건의 cursor, 탈퇴·노트 이동·안건 삭제·화자 변경·승인 버전 변경, 재시도와 동일 페이지를 검사한다.
- 같은 DB snapshot의 본문과 fingerprint, 전사 경계 뒤 append와 경계 안 변경을 구분해 검사한다.
- 같은 자료에서 기존 전건 업무 조회와 추가 제한 조회의 DB 반환량·SQL 수·응답량·지연을 비교하고 실행 계획의 실제 검사량을 기록한다.
- chatbot %8에 생성 계약과 실제 요청·응답 예시를 전달해 AI DTO 파싱과 continuation 의미를 pair 검사한다. AI 구현 자체는 APP-1160에 남긴다.
- 검증: 관련 통합·API 검사와 아래 마지막 관문.
- 되돌리기: 테스트 자료는 Testcontainers에만 저장한다. 운영 데이터를 변경하지 않는다.

## 마지막 관문

`./gradlew spotlessCheck build`를 변경 완료 후 전체 실행하고, REST 계약은 별도로 `./gradlew clean openapi3`로 생성한다. 새 operation·오류·보안·schema와 기존 public 계약 차이를 확인한다. WebSocket 계약 변경은 없으므로 asyncapi 검증은 추가하지 않는다.

로컬 Java 25는 `/Users/min/.sdkman/candidates/java/25.0.4+1.1-librca`에 있다. 필요 시 이 경로를 `JAVA_HOME`으로 지정한다. Docker 엔진은 사용 가능하다. CI 테스트는 저장소 변수에 따라 생략될 수 있으므로 로컬 결과를 근거로 삼는다.

## 안 하는 것

새 그래프 DB, server 벡터 색인, AI 모델·reranker 선정, AI의 도구 루프·보충·최종 답변 변경, 과거 전체 snapshot 보존, 쓰기 멱등성 재설계, web UI 변경은 하지 않는다. 공개 API와 기존 내부 소비자를 교체하지 않는다.
