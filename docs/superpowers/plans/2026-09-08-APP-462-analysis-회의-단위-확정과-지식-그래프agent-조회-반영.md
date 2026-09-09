# analysis 회의 단위 확정과 지식 그래프·agent 조회 반영

- 이슈: [APP-462](https://linear.app/minswon/issue/APP-462)
- spec: docs `origin/docs/app-462/approved-knowledge:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-462/spec.md` @ `4d8cac8`
- AI 계약: docs `origin/docs/app-461/project-analysis:contracts/specs/openapi3-ai.yml` @ `fd30f0c`, AI `7c9d66ef`
- APP 브랜치: `feature/app-462-approved-knowledge` ← `origin/feature/app-460-analysis-review @ eca02a99`
- 병합: APP-460 선행 변경과 통합 검증 후 PR로 조율한다. 현재 dev에는 승인 모델이 없다.
- 검증: `./gradlew spotlessCheck build`; 생성 계약은 `./gradlew clean openapi3`와 docs 미러로 확인한다. 매 커밋 전체 테스트는 실행하지 않는다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 승인 입력과 효과를 표현할 수 있나 | AI 생성 계약의 APPROVED/REVIEW, support 목록, nullable 조건 및 원문 해제를 확인했다. 현재 Project에는 설명·승인 판이 없어 저장부터 추가한다. |
| 실측 | 임의 규모 제한을 두나 | 프로젝트 전체 승인 집합으로 시작하고 모델용 선별은 AI에 둔다. 목록·상세의 원본 이어 읽기는 owner spec을 따른다. |
| 경계 | 기존 호출 경로는 어디인가 | Project.update는 UpdateProjectService에서 호출하며 현재 잠금 없이 읽는다. APP-460은 전체 source 읽기·검토본과 불변 요청을 제공한다. 기존 미검토 analysis는 승인 원본으로 사용하지 않는다. |
| 되돌리기 | 원본을 잃나 | Project의 기준 판과 승인 전용 표만 추가한다. 기존 설명·전사·명제는 덮지 않고 이전 승인 값은 후속 승인 기록에서 보존한다. |
| 사람에게 물은 것 | 지금 구현할 경계는 닫혔나 | 사용자가 fd30f0c로 소비자 연결을 요청했다. 승인 화면과 관계 수락의 APP-460 public 연결은 후속 승인 단위의 선행조건이며 이번 원본·요청 저장을 막지 않는다. |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| project/domain/Project.kt, UpdateProjectService, ProjectRepository/JPA/구현 | 설명과 이름, 무잠금 수정 | 설명 기준 판과 승인 판, 프로젝트 잠금 아래 설명 실제 변경만 판 증가 |
| project/domain/ApprovedKnowledgeItem·Relation·Evidence, KnowledgeReference | 없음 | 승인 전용 현재 항목·고정 관계 끝점·원본 근거와 열린 관계 값 |
| project/application/ApprovedKnowledgeRepository, infra/persistence 구현 | 없음 | 승인 표 영속 경계. 첫 단위는 공개 쓰기 경로를 만들지 않는다. |
| project/application/dto/ProjectKnowledgeSnapshot, ReadProjectKnowledgeHandler/Service, QueryDao | 없음 | 권한 및 workspace 대조, 같은 RR 전체 원본 조회, 실제 참조 일치 검증 |
| project/presentation/api/ProjectKnowledgeController·DTO 및 조회 Service | 없음 | 내부 항목 목록/상세의 승인 버전과 독립 관계·근거 페이지 |
| project/application/CaptureProjectAnalysisRequestHandler/Service, domain/ProjectAnalysisRequest | 없음 | 같은 읽기의 원본·검토본과 정확한 요청 본문 저장 |
| project/infra/ai/ProjectAnalysisPayloadFactory, 기존 HeymoaAiApi | 회의 분석 전송만 존재 | 프로젝트 비교·요약 목적별 불변 본문 전송 |
| project/application/ProjectAnalysisResultValidator·Record/Receive, callback Controller/DTO | 없음 | 목적·실행·입력·출처·명시 효과 형식 대조와 미승인 callback 보관 |
| db/migration/V51 이후 | dev 최댓값 V45, APP-460 V46~50 | 설명/승인 판·승인 표, 프로젝트 분석 요청 보관을 추가 |

공통 접두사는 `src/main/kotlin/com/heymoa/`이며 테스트는 대응하는 `src/test/kotlin/`이다.

## 순서

### 1. 실제 설명 판과 승인 원본

- Project.descriptionRevision/approvalVersion은 최초 기준 0으로 저장한다. 정규화된 설명이 실제 바뀔 때만 descriptionRevision을 증가시키고 이름 변경은 영향을 주지 않는다. UpdateProjectService는 프로젝트 행을 잠근 뒤 수정한다.
- 승인 item/relation/evidence 전용 표를 추가한다. 업무 상태는 OPEN/COMPLETED/CANCELLED, 비업무 null이다. 관계 종류는 문자열이며 label/definitionVersion/conditions를 보존한다. 원장 상태를 재사용하지 않는다.
- ReadProjectKnowledgeService는 REQUIRES_NEW·REPEATABLE_READ로 workspace 및 현재 멤버 권한, 프로젝트 설명/승인 판과 전체 승인 원본을 함께 읽는다. 참조 불일치·근거 누락을 빈 집합으로 숨기지 않는다. QueryDao는 프로젝트 소속 행만 읽고 모델 의미를 계산하지 않는다.
- 검증: Project 도메인/수정 회귀와 ReadProjectKnowledgeServiceIT. 같은 설명·이름 변경/실제 설명 변경, 동시 수정 판 증가, 빈 승인본, 열린 관계·조건·실제 근거, workspace/멤버/끝점/근거 불일치와 RR를 확인한다.
- 되돌리기: 앱 변경을 되돌리고 additive 표·열은 남긴다. 승인 쓰기 공개 경로는 아직 없다.

### 2. 승인 지식 읽기 계약

- 내부 항목 목록과 상세를 Controller·presentation DTO로 제공한다. 기존 internal token에 workspaceId/requestedBy 권한을 추가 확인한다. approvalVersion CAS와 after ID 소속을 대조하고 다음 페이지를 제공한다.
- 상세 relations/evidence는 별도 limit/after/hasMore/nextAfterId이며 limit=0 봉투는 null이다. 현재 항목과 과거 유효성 해제 항목을 구분한다. 임의 semantic query나 저장 cursor는 만들지 않는다.
- 검증: 관련 API/DocsTest에서 실제 DTO·페이지·접근 거절·버전 변경·근거 소속을 확인한다. 생성 계약은 clean openapi3로 만들고 server owner 미러를 갱신한 뒤 AI에 전달한다.

### 3. 프로젝트 분석 요청과 결과 보관

- Capture는 같은 RR 원본과 비교 시 APP-460의 검토본·전체 source를 함께 보관한다. 실제 원본 없는 빈 값을 합성하지 않는다. 동일 requestId 재접수는 권한과 목적·검토/승인 기준을 대조한 뒤 보관 본문으로 수렴한다.
- 프로젝트 분석 요청 표에 purpose·projectId·nullable noteId·요청자·원본 사실·본문·runId/inputVersion·callback을 저장한다. HeymoaAiApi의 새 POST는 트랜잭션 밖에서 보관 본문만 전송한다.
- callback은 원본 ID/revision/근거와 목적·실행을 대조한다. update의 생략/명시 null, support 목록·addition 출처와 열린 관계 조건을 보존하고 승인 표에는 쓰지 않는다. 200 상태와 204 callback 보관을 구분한다.
- 검증: 관련 PG+MockWebServer/API/Docs 테스트 후 AI 실제 route가 만든 합성 callback과 왕복한다. callback 선행·지연 receipt·중복·변조·원본 변경·미승인 격리를 확인한다.

### 4. 승인과 개념 요약 현재 조회

- APP-460의 관계 검토·public 흐름 및 실제 비교 결과가 연결된 뒤 승인 효과·이전 값 이력·프로젝트 → note → review 잠금과 원자적 승인 계획을 보강한다. 현재 원본/관계 판 불일치를 자동 수정하지 않는다.
- 프로젝트 설명/승인 기준과 요청을 대조하는 요약 조회·갱신 상태, 내부 concept-summary 경로를 연결한다. 요약 실패는 승인 트랜잭션 밖에 남긴다.
- 이 단위의 파일별 승인 계획은 위 실제 저장 모델·검토 계약으로 확정한다. 현재 첫 단위로 승인 전체 완료를 주장하지 않는다.

## 마지막 관문

관련 검증 후 전체 spotlessCheck build, clean openapi3와 미러 대조, AI·web 실제 소비자 통합을 확인한다. 병합은 선행 APP-460과 함께 조율한다.

## 안 하는 것

관계 kind별 의미 분기, AI 모델 입력 해시, 원장 HUMAN revision, 새 범용 workflow/outbox/worker, 과거 미승인 원본의 승인 일괄 승격, 없는 실명·기한·출처 보충은 추가하지 않는다.

## 1단계 검증 checkpoint

설명 판과 승인 원본 저장·RR 조회를 구현했습니다. 최초 관련 ProjectControllerApiTest/ProjectRepositoryIT/ReadProjectKnowledgeServiceIT 15개가 통과했고, 끝점 revision 불일치와 과거 관계의 외부 프로젝트 참조 거절을 보강한 조회 IT 7개도 통과했습니다. Gradle 선택 실행에 따라 기존 Kotest 단위 묶음이 함께 실행됐으며 전체 gate는 아직 실행하지 않았습니다.

근거 ID 목록은 기존 문자열 배열 매핑과 동일한 PostgreSQL text[]로 저장합니다. List<String> JSON 매핑을 함께 등록했을 때 기존 transcript_analysis_runs.drop_reasons의 스키마 검증이 JSON으로 오인되는 실패를 재현해 이 저장 표현으로 수정했습니다. 기존 전사 표와 계약은 변경하지 않았습니다.

다음 DTO checkpoint는 목록·상세뿐 아니라 concept-summary의 상태, 현재 원본 판과 마지막 성공의 생성 기준 판, 결과 버전 및 stale 봉투를 함께 포함합니다. 요약 요청·성공 보관이 연결되기 전에는 가상의 성공/빈 상태를 실제 제공자 계약으로 발표하지 않습니다. 현재 공개 승인 쓰기·지식 HTTP·AI 요청 연결은 아직 구현하지 않았습니다.

## 2단계 파일별 보강

ListProjectKnowledgeService/GetProjectKnowledgeService는 기존 RR 원본 Handler를 재사용해 목록·상세 페이지와 after ID 소속을 대조합니다. ProjectKnowledgeController/Response는 APPROVED 참조와 원문을 presentation에서 직렬화합니다. 잘못된 페이지 조합은 400, 항목 소속 없음은 404, 승인 판 변경은 409입니다.

ProjectConceptSummary와 V52는 프로젝트별 최신 접수 상태·마지막 성공을 별도 JSON 값으로 보관합니다. 생성/종결 메서드는 실제 요청 ID와 기준 판을 받아 늦은 이전 종결을 무시하고, 실패·근거 부족에서 이전 성공을 유지합니다. ReadProjectConceptSummaryService는 같은 RR에서 권한·프로젝트 두 판·보관 상태를 읽습니다. 이 단위는 요청/AI callback HTTP 연결을 만들지 않으며 GET은 무변경 조회입니다.

ProjectKnowledgeControllerApiTest는 실제 PG 목록/상세 독립 이어 읽기, 권한/다른 프로젝트 cursor, 판 변경, 요약 생성·실패·늦은 결과·stale를 확인합니다. ProjectKnowledgeControllerDocsTest는 실제 DTO 세 경로와 오류를 기술합니다. 관련 검사 뒤 clean openapi3 한 번으로 생성 계약을 만들고 owner docs mirror로 전달합니다.

## 2단계 검증 checkpoint

실제 PG HTTP 3개 흐름과 DTO/오류 문서화·노출 enum 검증을 통과했습니다. 전체 테스트는 clean openapi3 중 1,470개/실패 0개였고, 이후 operation 설명 정합성 실패를 문서화 코드에서 고쳤습니다. 최종 생성은 clean test --tests "*DocsTest" openapi3로 모든 문서화 스니펫을 새로 만들며 제품 전체 테스트를 불필요하게 반복하지 않습니다.

필수 requestedBy 누락과 approvalVersion 타입 오류가 공통 예외 처리에서 500으로 떨어지는 실패를 재현하여 400으로 매핑했습니다. 새 페이지 조합 오류는 BAD_REQUEST, 항목 소속 없음은 NOT_FOUND, 승인 판 변경은 PROJECT_KNOWLEDGE_CONFLICT(409), 원본 참조 불일치는 PROJECT_KNOWLEDGE_UNAVAILABLE(503)입니다.

조회 HTTP와 요약 상태 저장은 완성했지만 프로젝트 분석 요청/AI callback 쓰기와 생성 요청은 아직 연결하지 않았습니다. APP-460 public/watchdog, APP-462 전체 승인·프로젝트 분석 왕복, AI provider/web 통합을 다음 범위로 유지합니다. 병합하지 않았습니다.

최종 문서화 생성 실행은 756 tests/실패 0으로 통과했습니다. 생성 계약은 57경로이며 docs main의 53경로에서 삭제 0, APP-460 callback 1개와 APP-462 내부 조회 3개만 추가됐습니다. 기존 public 경로와 public 도달 schema는 구조 대조 결과 모두 동일하여 web 생성 사본 변경은 없습니다.

## 실제 조회 응답 교환

APP462_KNOWLEDGE_EXPORT_DIR를 지정한 ProjectKnowledgeControllerApiTest 3개가 통과했고 /tmp/pro-34-app462-knowledge-exchange-e292fc4f에 요청/query와 실제 HTTP 응답 바이트 6쌍을 내보냈습니다. 목록 첫/후속, 상세 첫/근거만/관계만, 마지막 성공과 최신 실패 요약입니다. current=false 관계도 포함합니다. 토큰/헤더는 내보내지 않습니다. 요약 상태는 합성 저장 fixture이며 AI 생성 왕복을 주장하지 않습니다.
