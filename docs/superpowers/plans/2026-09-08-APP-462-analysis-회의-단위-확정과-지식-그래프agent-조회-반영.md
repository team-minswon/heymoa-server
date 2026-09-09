# analysis 회의 단위 확정과 지식 그래프·agent 조회 반영

- 이슈: [APP-462](https://linear.app/minswon/issue/APP-462)
- spec: docs `origin/docs/app-462/approved-knowledge:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-462/spec.md` @ `691556f`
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
| project/infra/ai/ProjectSummaryRequestWriter, 기존 HeymoaAiApi | 회의 분석 전송만 존재 | 프로젝트 비교·요약 목적별 불변 본문 전송 |
| project/application/Record/Receive·출처 범위 DTO, callback Reader/Controller/DTO | 없음 | 목적·실행·입력·출처·명시 효과 형식 대조와 미승인 callback 보관 |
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

## 3a 요약 접수·전송·종결 저장

먼저 CONCEPT_SUMMARY만 연결합니다. ProjectAnalysisRequest와 V53은 목적·프로젝트/요청자·원본 두 판·불변 요청 본문·AI 실행/입력/종결 본문을 저장합니다. 향후 COMPARISON도 같은 요청 저장을 쓰되, 이번 서비스는 회의 입력이나 비교 효과를 임의로 만들지 않습니다.

CaptureProjectSummaryRequestHandler는 프로젝트 행 잠금과 RR 아래 실제 current 승인 원본을 읽고 요청과 ProjectConceptSummary.begin을 함께 저장합니다. 같은 요청 ID는 저장 본문으로 수렴하며 begin을 다시 하지 않습니다. 최초 생성 경합 또는 RR 충돌은 전체 트랜잭션을 새 읽기로 한 번 재시도합니다. 권한·프로젝트·요청자·기대 설명/승인 판이 다른 ID 재사용은 거절합니다. 외부 호출은 커밋 후 기존 HeymoaAiApi를 통해 저장 본문으로 수행합니다.

ProjectSummaryRequestWriter는 APP-461 입력 DTO를 따릅니다. 관계 current는 조회 값이며 생성 입력에는 포함하지 않고 실제 current 관계만 전달합니다. 모델 입력 해시/의미 판정은 만들지 않습니다. RecordProjectAnalysisResponseHandler는 실행 식별자만 고정하며 TERMINAL 200을 본문 저장으로 대체하지 않습니다.

ReceiveProjectSummaryCallbackService는 프로젝트 → 요청 잠금 순서로 종결을 대조하고 요청 callback과 요약 상태를 같은 트랜잭션에 저장합니다. 이전 요청의 늦은 결과도 그 요청에 보관하되 최신 생성 상태를 덮지 않습니다. 성공 출처는 보관 입력의 DESCRIPTION revision 또는 APPROVED item/revision·근거 ID 범위와 대조합니다. 실패/근거 부족은 마지막 성공을 유지합니다. HTTP callback 공개와 생성 계약은 저장/전송 단위 검증 뒤 다음 checkpoint로 연결합니다.

관련 PG/MockWebServer 검증은 실제 전송 본문, 같은 ID/동시 접수, 원본 CAS, callback 선행·지연 receipt·중복·변조, 오래된 요청 종결·이전 성공 유지·트랜잭션 롤백에 둡니다. 전체 테스트를 매 커밋 반복하지 않습니다.

## 3a 책임 경계 수정

사용자 검토에 따라 ProjectSummaryResultValidator를 제거합니다. 검증기를 여러 개로 나누는 대신 전송 형태는 ProjectAnalysisApiResponse / ProjectSummaryCallbackRequest가 표현하고, 요청 소속과 실행 고정은 ProjectAnalysisRequest.bindExecution이 지킵니다. 결과는 ProjectSummaryCompletion의 성공/실패 타입으로 전달하며 요약 상태 전이는 ProjectConceptSummary.finish가 맡습니다. 각 문장·출처·결과는 자신의 필수값과 조합만 지키며 전체 요청·저장소를 알지 않습니다. 수신 서비스는 보관 입력의 revision/항목/근거 소속만 대조합니다.

요청 생성의 Map 조립도 ProjectSummaryAnalysisApiRequest로 바꿉니다. 기존 저장 본문의 필드 및 공개 조회 응답은 유지하고 보관 원문을 다시 조립해 전송하지 않습니다. String TSID 저장/외부 계약을 유지하며 실행 ID 검사에는 기존 TSID 라이브러리를 사용합니다. callback 재전달 비교는 저장소의 JSON 값 동등성 조회가 담당하며 원문은 TEXT로 보존합니다. JSON 필드 순서나 정수 노드 표현 차이를 충돌로 만들지 않습니다.

AI 7e57497은 실제 조회 교환 파일 6개를 원문 그대로 소비했고 431de879에서 대화 도구까지 연결했다고 보고했습니다. 요약 교환의 원본 요청·AI receipt/callback/terminal receipt는 src/test/resources/fixtures/project-summary-exchange에 원문 및 해시로 보존합니다. 실제 AI FastAPI/PG와 합성 모델이 생성한 파일이며 서버 검증은 원본 요청에 해당하는 합성 DB 사실을 복원한 서비스 저장 경계입니다. callback HTTP route 및 전체 제품 통합 완료를 주장하지 않습니다.

변경 후 요약 접수 PG 4개, 수신 PG 6개(실제 AI 교환 1개 포함), 전송 DTO 3개, 기존 지식 조회 PG HTTP 3개와 문서화 7개가 통과했습니다. 전체 테스트는 반복하지 않았습니다.

유지보수 경계도 분리합니다. ProjectConceptSummary에는 상태 전이를 두고, 생성 기록·성공 기록·요약 본문·종결 결과는 각각의 도메인 파일에 둡니다. callback 접수 DTO, 결과 DTO, JSON 읽기 설정은 각각 ProjectSummaryCallbackRequest, ProjectSummaryResultRequest, ProjectSummaryCallbackReader가 맡습니다. 결과 본문의 문장/출처처럼 같은 계약에 속한 구성요소는 함께 둡니다. Reader는 설정된 ObjectReader를 재사용하며 업무 규칙이나 저장소를 알지 않습니다. 서버 AppErrorType과 목적·상태·출처 enum은 유지합니다. AI error.code는 실제 계약이 열린 문자열이므로 enum으로 제한하거나 미지의 값을 치환하지 않고 원문을 보존합니다.

Reader/Writer는 실제 입출력 경계로 연결합니다. ProjectSummaryRequestWriter는 내부 승인 스냅샷을 전송 본문으로 만들고 ProjectSummaryRequestReader는 같은 DTO 계약으로 보관 본문을 내부 ProjectKnowledgeSnapshot으로 복원합니다. 생성 입력에 포함되는 관계는 current 관계라는 계약에 따라 읽으며 조회용 관계 원본을 재판정하지 않습니다. ProjectSummaryCallbackReader는 callback 전송 형식을 읽고 원문과 일치하는 ReceiveProjectSummaryCommand를 반환합니다. application은 ObjectMapper/JsonNode나 전송 DTO를 직접 사용하지 않습니다. 저장 callback의 JSON 값 동등성은 ProjectAnalysisRequestRepository가 PG에서 확인하고 동일 요청의 원문은 그대로 남깁니다. 통합 fixture는 열린 관계·당시 label/version·조건·근거가 Writer/Reader를 왕복해 내부 원본과 일치하는지 확인합니다.


## 2026-09-09 규칙 재점검

현재 APP-462 변경과 그 호출 경계에 architecture, exception-handling, logging, api-contract, data-migration, testing, docs-layout, issue-tracking 규칙을 다시 대조했습니다. 전반 준수 완료로 판정하지 않습니다.

- 관측성: 요약 접수·실행 연결·종결 저장 로그를 실제 커밋 이후에 기록합니다. 롤백 때 완료 로그가 남지 않는 PG 검증을 추가했습니다. 외부 HTTP는 기존 OutboundHttpLoggingInterceptor를 재사용합니다. 외부 응답 및 JSON 파싱 예외가 사용자 본문을 로그로 운반하지 않도록 원인 예외를 그대로 전달하지 않고 기존 503/400 오류로 변환합니다.
- DB 경합: DataIntegrityViolationException 전체를 재시도하던 범위를 요청 PK와 요약 PK의 최초 저장 충돌로 제한했습니다. FK 등 다른 무결성 실패는 재시도하지 않습니다. 프로젝트 → 요청 잠금 순서와 callback·요약 원자 저장을 유지합니다.
- 삭제 회귀: 회의 없는 프로젝트도 요약 기록 때문에 삭제가 실패하는 FK 오류를 실제 PG에서 재현했습니다. V54는 프로젝트 소유 요약·분석 요청 FK에만 CASCADE를 추가합니다. 기존 V51/V52는 수정하지 않으며, 삭제 후 복원에는 백업이 필요함을 SQL에 기록합니다. origin/dev 최댓값 V45와 선행 APP-460 V46–V50, APP-462 V51–V54의 적층 관계를 확인했습니다.
- 조회 계층: 엔티티 전체 조회 후 변환을 Q DTO 직접 투영으로 변경했습니다. 중첩 DTO에 대한 현재 KSP 생성 오류를 확인하여 Item/Relation/Evidence를 각각 ProjectKnowledgeItem/Relation/Evidence 파일로 분리했습니다. JSON 출처는 같은 컬럼 경로를 읽으며 null을 유지합니다.
- 계약: 닫힌 요약 section/source type은 도메인 enum을 응답에 직접 사용하고 노출 값 테스트를 유지합니다. TSID는 저장·전송 시 13자리 문자열이라는 기존 규칙을 따르며, 생성은 @Tsid, AI 실행 값은 기존 라이브러리로 검증합니다. AI error.code와 관계 kind는 열린 계약이므로 enum으로 축소하지 않습니다.

남은 판단과 작업:

1. 승인 근거인 회의 삭제는 현재 FK 오류로 막히며 spec에 보존/삭제 정책이 없습니다. 명시적 차단 또는 근거 보존 후 삭제 중 사용자 결정을 요청했습니다. 근거 FK를 임의로 CASCADE로 바꾸지 않습니다.
2. 목록·상세는 전체 승인 snapshot을 먼저 읽고 메모리에서 페이지를 나눕니다. 근거별 note/segment/proposal 조회도 있어 데이터 증가 시 비용이 커집니다. Q DTO 수정만으로 DB 페이지 제한이나 이 조회 비용이 해결되었다고 주장하지 않습니다.
3. public 생성, 비교 callback, 전체 승인, APP-460 public/watchdog 및 제품 전체 통합은 별도 남은 구현입니다. 이번 점검은 현재 APP-462 변경 및 호출 경계이며, 선행 PRO-34 모든 변경의 전체 재검토를 완료한 것은 아닙니다.

현재 수정은 사용자 검토용 미커밋·미push입니다. 관련 PG·HTTP·문서화·로그·오류·enum 검증 뒤 전체 gate는 최종 단계에서 실행합니다.


## 3b 요약 callback HTTP 연결

ProjectSummaryCallbackController는 기존 내부 경로 /internal/v1/callbacks/project-analyses/{requestId}를 사용하고, 인증은 기존 /internal/** token 체인에 맡깁니다. 원문은 ProjectSummaryCallbackReader로 읽고 ReceiveProjectSummaryCallbackService의 저장 커밋이 완료된 뒤 204를 반환합니다. 서비스에 JSON 직렬화나 HTTP 응답 책임을 넣지 않습니다. 현재 CONCEPT_SUMMARY만 지원합니다.

실제 AI 교환 fixture 검증은 ReceiveProjectSummaryCallbackServiceIT에서 ProjectSummaryCallbackControllerApiTest로 옮겼습니다. 같은 원문으로 두 번 204, 출처 revision 불일치 400의 무변경, 다른 입력 버전 재전달 409, 늦은 terminal receipt와 최초 보관 원문 유지를 HTTP+PG에서 확인합니다. APP462_SUMMARY_CALLBACK_EXPORT_DIR 지정 시 합성 callback과 실제 server 응답·보관 값을 토큰 없이 내보냅니다. 서비스 IT는 독립적으로 승인 근거 대조·동시 종결·롤백·이전 성공 보존을 검증합니다.

ProjectSummaryCallbackControllerDocsTest는 실제 Reader를 사용하는 슬라이스로 성공, 형식 400의 서비스 미호출, 인증 401의 서비스 미호출, 저장 경계 404/409/503을 문서화합니다. 신규 enum은 ExposedEnumContractTest에서 고정합니다. 생성 계약과 APP-462 spec은 docs/app-462/approved-knowledge 소유 경로만 갱신하며 다른 담당 브랜치는 수정하지 않습니다.


3b 전체 gate는 clean openapi3 build로 1,495 tests / 실패 0 / 오류 0 / 생략 0을 확인했습니다. 이후 생성물 대조에서 callback의 스칼라 근거 배열 원소 타입 및 결과 객체 내부 필수 필드를 보강했습니다. 이 보완은 DocsTest descriptor만 바꾸며 전체 제품 테스트를 반복하지 않고 clean 문서화·계약 생성을 다시 수행합니다.

실제 server 교환 산출물은 /tmp/pro-34-app462-summary-callback-http/callback.json 및 server-receipt.json입니다. callback은 AI 교환 fixture와 바이트가 같고, 서버 응답은 두 번 모두 204/빈 본문, 저장 결과는 SUCCEEDED입니다. 서버 receipt에는 원본 요청·callback 보관 값과 마지막 성공의 runId/resultVersion 및 callback SHA-256을 포함하며 토큰은 내보내지 않습니다.


최종 clean 문서화·계약 생성은 765 tests / 실패 0으로 통과했습니다. 생성 계약은 58경로이며 기존 57경로의 operation은 모두 동일하고 프로젝트 분석 callback 한 경로만 추가됐습니다. public에서 도달하는 62개 schema도 동일합니다. 조건부 결과 객체의 필수 필드·근거 ID 배열 원소 타입·internal token·204/400/401/404/409/503을 생성물에서 대조했고 owner docs mirror와 바이트를 일치시켰습니다. public 계약 변화가 없어 web 사본·생성 클라이언트 변경은 없습니다. 현재 코드와 docs는 미커밋·미push이며 승인 원본 회의 삭제 정책은 여전히 미정입니다.


## 3c 비교 요청 저장·전송 단위

다음 단위는 비교 입력과 receipt 연결까지이며 비교 callback·승인 효과 적용은 뒤에 연결합니다. 프로젝트 → 회의 → 검토본 잠금 아래 같은 RR의 현재 승인 원본, 전체 회의 원본, 지정한 검토본 ID/revision을 보관합니다. 원장 head와 검토 항목 provenance의 불일치는 기존 APP-460과 같이 충돌로 남깁니다. 동일 requestId는 저장한 목적·요청자·회의·검토본·두 프로젝트 판과 대조한 뒤 최초 원문으로 수렴합니다.

ProjectAnalysisRequest와 V55에 nullable noteId/reviewId/reviewRevision을 추가합니다. 기존 요약 행은 null 그대로 유지하고 인공 값을 채우지 않습니다. 비교 request의 noteId로 receipt를 대조하며 현재 요약 callback Reader는 비교 목적을 명시적으로 거부합니다. 비교 요청은 아직 public/자동 실행에 연결하지 않습니다.

공유 프로젝트 입력 형식은 ProjectAnalysisProjectInput으로 옮겨 summary/comparison Writer가 같은 필드 매핑을 사용합니다. 기존 MeetingAnalysisPayloadFactory는 inputs 생성 경계를 노출하여 비교 Writer가 같은 실제 화자 출처·applyOrderKnown·원본·검토본을 재사용합니다. JSON은 infra 안에 두며 application은 내부 source/review DTO만 전달합니다. 비교 capture Handler/Service와 Command를 별도 파일로 두고 원본 head 대조는 회의 검토본 읽기 Handler로 공유합니다.

검증은 비교 접수 PG·MockWebServer에서 원본 전체/검토본 연결, 같은 ID 재전달, 프로젝트·회의·검토본 CAS/권한, receipt noteId 불일치와 요약 상태 무변경을 확인합니다. APP-460 검토본/요청과 기존 요약의 관련 회귀를 함께 실행하고 전체 테스트는 반복하지 않습니다. 실제 AI DTO에는 export 원문을 변경 없이 대조하도록 공유합니다.


3c 검증은 비교 접수/전송과 기존 회의 검토·요약 관련 28개, 후속 권한/목적 차단·기존 회의 요청/실제 교환 회귀 19개가 통과했습니다(중복 제외 41개). 전체 테스트는 반복하지 않았습니다. 비교 원문 /tmp/pro-34-app462-comparison-exchange/comparison-meeting.json은 실제 AI CreateProjectAnalysisRequest.model_validate_json에 바이트 변경 없이 통과했습니다. manifest.json은 이 원문의 SHA-256과 DTO 검증 범위를 기록합니다. 화자 출처가 없는 fixture는 null 그대로이며 AI 실행 준비 성공·모델 호출·비교 callback 저장은 주장하지 않습니다.


## 3d 비교 실패 종결 수신

실제 AI 교환이 FAILED/NOT_READY로 끝난 원문을 보존하는 최소 단위입니다. 공용 프로젝트 callback 경로는 목적별 Reader/수신 서비스를 분기합니다. 요약은 기존 성공·실패 처리를 유지하고 비교는 이번 단위에서 실패만 받습니다. 비교 성공은 아직 거절하여 검증하지 않은 효과를 보관하거나 승인하지 않습니다.

ProjectComparisonFailureCallbackRequest는 종결·실패·null result/resultVersion 및 오류 필수값만 검사합니다. JSON 강제 변환 정책은 presentation 한곳에서 공유합니다. ReceiveProjectComparisonFailureService는 프로젝트 → 요청 잠금 아래 저장 원본의 purpose/project/note/run/input을 대조하고 callback 원문을 저장합니다. 새 표·컬럼·상태 머신은 만들지 않습니다. 커밋 이후 실패 보관 로그만 남기며 열린 AI 오류와 원문은 로그로 내보내지 않습니다. 요약 상태·승인 판·검토본을 수정하지 않습니다.

실제 AI 원본 callback/receipt를 fixture로 보존하고 HTTP+PG에서 선행 callback/늦은 receipt, 두 번 204, 변조 409, 성공 비교 거절 및 요약 상태 무변경을 검증합니다. 기존 요약 API/서비스 회귀와 관련 DocsTest를 실행하고 같은 경로의 생성 계약·owner spec만 갱신합니다. 원본 회의 삭제 정책은 미정 그대로입니다.

ProjectComparisonReadyExchangeIT는 후속 성공 비교 교환을 위한 별도 PG 원본을 만듭니다. ApplyTranscriptAnalysisRunService로 인용 있는 명제를 반영하여 실제 completionOrder를 발급하고, ReceiveDiarizationResultService로 합성 빈 turn 결과를 받아 전체 전사를 읽고 null 매핑과 성공을 같은 트랜잭션에 저장합니다. 검토본은 이 원장의 인용을 가져오고 승인 항목과 근거는 저장 모델로 생성하여 승인 판 1에서 읽습니다. 기존 NOT_READY export를 수정하지 않고 APP462_READY_COMPARISON_EXPORT_DIR에 request.json과 SHA-256·실제 종결 순서를 담은 manifest.json을 내보냅니다. AI가 이 원문의 run/range로 진행 이력을 구성하며 server는 준비 판정이나 출처 추정을 하지 않습니다.

검증에서 명시 null 결과와 필드 누락을 구분하지 못한 JSON 경계를 재현하여 필수 DTO 필드로 고쳤습니다. 최종 Reader·실제 HTTP 관련 7개와 clean 문서화·기존 요약 수신·계약 252개 검증이 통과했습니다. 준비 export PG 검증 1개도 통과했습니다. 초기 실행에 Kotest 524개가 자동 포함되어 후속 실행은 임시 Gradle init의 JUnit 엔진 필터로 해당 테스트에 한정했습니다. 생성 계약은 58경로 중 internal 프로젝트 callback 한 경로만 바뀌며 public 도달 schema 62개는 동일합니다. 전체 build는 이번 checkpoint에서 반복하지 않았습니다.

## 3e 비교 성공 보관

AI 실제 원문 교환의 성공 결과를 미승인 요청에 보관합니다. 비교 DTO는 성공·실패를 함께 표현하고 관계/명시 효과/미해결 항목을 읽습니다. presentation에서 고정 값 형식과 필수/생략/null을 검사하고, application에는 검토 참조·승인 참조와 각각의 근거 사용 목록만 전달합니다. 변경 값의 생략/명시 null과 생성 당시 관계 이름·정의 버전은 callback 원문으로 보존합니다. 이 단위는 승인 효과를 적용하거나 원장·승인 지식을 변경하지 않습니다.

ProjectComparisonRequestReader는 보관 요청을 검토 항목별 포함 여부·revision, 승인 항목별 revision·근거, 전체 전사 ID의 읽기 DTO로 복원합니다. ReceiveProjectComparisonCallbackService는 기존 프로젝트 → 요청 잠금/멱등 경계를 유지하며 그 요청의 출처 범위에 대한 참조만 대조합니다. 관계 kind의 허용 의미·방향 판단을 서버에 추가하지 않고 type=REVIEW→APPROVED라는 전송 형식과 저장 출처만 확인합니다. 새 DB 표/컬럼, 범용 Validator는 없습니다.

실제 성공 callback을 무수정 fixture로 보존하고 서버 HTTP+PG에서 두 번 204, 늦은 receipt, 근거·revision·포함 항목 변조 롤백, 현재 원본 판 변경 후 과거 요청 보관과 승인 지식 무변경을 검증합니다. DTO는 내용/current/taskStatus의 생략 허용·명시 null 거절과 담당/기한의 명시 null 보존을 확인합니다. 성공 교환 뒤에 별도 승인 트랜잭션을 연결하며 원본 삭제 정책은 미정 그대로입니다.


3e 검증은 실제 성공 callback HTTP·PG 1개와 기존 요약/실패 HTTP 2개, nullable 필수·명시 효과 Reader 회귀를 포함하여 최종 문서화/수신/normalizer/enum 269개가 통과했습니다. clean 이후 Kotlin 컴파일러 메모리 부족으로 중단되어 실행 옵션 `-Pkotlin.daemon.jvmargs=-Xmx2g`만 추가해 재개했습니다. 저장소 빌드 설정은 바꾸지 않았고 전체 build는 반복하지 않았습니다. 생성 계약은 58경로 중 프로젝트 internal callback만 변경되며 public 도달 schema 62개는 동일합니다. restdocs가 병합한 결과 필드의 목적·성공/실패 분기만 전용 schema normalizer로 복원했습니다. 생성 YAML을 JSON Schema로 nullable 변환하여 실제 callback 세 개와 합성 요약 실패, 필수 필드 누락/효과 null/문자열 boolean 거절을 대조했습니다.

성공 서버 교환 파일은 `/tmp/pro-34-app462-ready-comparison-callback-http/{callback.json,server-receipt.json}`입니다. 원본 callback SHA-256은 `de0b981994273f267230f2328012106957ecc1ddd70aaf9ac664b551e70dd0a7`이며 원본 AI 바이트·서버 export·보관 callback이 같습니다. 보관 요청을 복원한 수신 fixture이고 승인 표는 모두 0건을 유지합니다. 승인 통합·실모델 품질 검증으로 확대하지 않습니다.

### 3e 소비자 경계 정정: REVIEW 전사 인용

24b85e96의 검토 항목별 기존 인용 대조는 AI 계약보다 좁았습니다. REVIEW는 보관 요청의 포함된 itemId/revision인지 확인하고, 관계 citations와 효과 support.citations는 보관된 회의 입력 전체 전사 ID에 대조합니다. 해당 검토 항목에 이미 붙은 인용일 필요는 없습니다. APPROVED의 approvedEvidence는 기존대로 해당 승인 항목의 근거에 대조합니다. 전사가 검토 항목을 의미상 뒷받침하는지는 AI 책임입니다.

기존 교환 원문 네 파일은 변경하지 않습니다. 별도 요청 ID로 보관 입력에 두 번째 합성 전사를 추가하고 검토 항목의 인용은 유지한 HTTP/PG 회귀에서, 관계와 support가 두 번째 전사를 참조할 때 수정 전 400을 재현했습니다. 이는 서버 저장 경계 회귀이며 새 AI 실행 또는 전체 준비 사실의 검증으로 보지 않습니다. 외부 전사·다른 revision·제외 항목의 거절도 유지합니다.

수정 후 HTTP/PG·Reader·Docs 관련 249개와 spotlessCheck, clean openapi3가 통과했습니다. 생성 계약 58경로와 필드 구조는 그대로이며 비교 성공 결과의 citations 설명 세 곳만 정정했습니다. 필수 nullable result/error 회귀와 원본 callback 재전달도 통과했습니다. 전체 build는 이번 checkpoint에서 반복하지 않았습니다.

### 지식 조회와 callback 식별자 경계

프로젝트 지식 조회의 경로·query 및 프로젝트 callback의 경로 식별자는 기존 TSID 타입으로 파싱합니다. 직접 만든 정규식은 제거하고 문자열 wire는 유지합니다. 범위를 넘는 식별자는 DB 조회 전에 400으로 반환하며 변환 실패 로그에는 원문 대신 예외 종류만 기록합니다. 승인 관계 kind는 열린 문자열의 빈 값만 거부하며 도메인에서 별도 명명 정규식을 강제하지 않습니다.

관련 HTTP/PG·Reader·Docs 30개와 spotlessCheck가 통과했습니다. 기존 비교·요약 원문 교환 fixture는 수정하지 않았습니다. 전체 승인 효과·public 통합과 원본 삭제 정책은 이 변경의 완료 범위가 아닙니다.

조회 DTO의 책임도 분리합니다. 목록/상세 요청 DTO가 limit 범위, cursor와 approvalVersion 동반 여부, 생략한 영역의 cursor 모순을 검사한 뒤 application Query로 변환합니다. 서비스는 presentation DTO를 의존하지 않고, 권한·승인 판·실제 저장 cursor 소속만 대조합니다. DTO 오류가 있을 때 저장 조회 서비스를 호출하지 않는 HTTP 회귀를 검증합니다. 독립 관계/근거 페이지와 기본값·현재 항목/오래된 요약 계약은 유지합니다.

DTO 분리 후 관련 HTTP/Reader/Docs 26개와 clean 문서화·계약 255개가 통과했습니다. 생성 계약 58경로는 기존 owner 미러와 바이트가 같고 SHA-256은 5de6d9ba72727b7a3a613a9b2f3ed6eeb8235e5252b5266bae50bd2d59ec5a6b입니다. 현재 APP-460의 공통 수정과 public 검토 단위는 별도 워크트리이며 통합 생성은 이후에 합니다.


## 4a 승인 항목 revision과 과거 관계 보존

먼저 승인 쓰기의 저장 단위를 구현합니다. 공개 승인 접수와 callback 효과 선택은 뒤에 연결하며 이 저장 단위를 사용자 승인 완료로 표시하지 않습니다.

- `ApprovedKnowledgeItem`은 명시적으로 전달된 최종 값만 적용하고 실제 변경일 때 revision을 올립니다. 변경 전 내용·현재성·업무 상태·담당/기한·근거를 `ApprovedKnowledgeItemRevision`으로 보존합니다. 값의 불변식은 도메인이 검사합니다.
- V56은 항목 revision 이력 표만 추가합니다. 과거 값이나 승인 시각을 추정해 채우지 않으며 기존 근거 FK/미정 삭제 정책을 바꾸지 않습니다.
- `WriteApprovedKnowledgeItemHandler`는 상위 승인 트랜잭션의 프로젝트 잠금 아래 실행하는 저장 경계입니다. 실제 프로젝트·근거 소속을 대조하고, 항목 도메인의 revision CAS·기존 근거 보존 아래 이전 값 저장·현재 값 변경·옛 끝점을 참조하는 현재 관계의 이력 전환을 원자적으로 수행합니다. 권한·검토본·비교 결과 CAS와 멱등 승인 기록은 상위 승인 유스케이스에서 연결합니다.
- 관계를 이력으로 전환해도 source/target revision, kind, label, definitionVersion, 조건·근거는 바꾸지 않습니다. 새 판의 관계를 만들려면 별도 명시 승인이 필요합니다. AI 소비자와 확인한 경계이며 기존 전송 형식은 바꾸지 않습니다.
- 다음 비교/요약은 기존 `ProjectKnowledgeSnapshot.current()` 경계를 사용합니다. 읽기 Handler가 현재 관계의 정확한 끝점 판을 검증하므로 불일치 행을 조용히 버리고 complete=true로 보내지 않습니다. 정상 이력 관계는 저장/상세에서 유지하고 모델 입력에서 제외합니다.

관련 PG 검증은 내용/상태/담당 해제와 근거 추가, 변경 전 값과 관계 끝점 보존, 동일 값 무변경, 오래된 revision 거절, 중간 실패의 전체 롤백을 봅니다. 이 검증 뒤 실제 승인 기록과 다음 비교 export를 연결합니다. 현재 단위로 전체 승인 또는 제품 통합 완료를 주장하지 않습니다.


4a 관련 PG·HTTP 24개가 통과했습니다. 신규 저장 경계 8개는 이전 값·관계 끝점 보존, 명시한 새 관계만 다음 분석 입력에 포함, 같은 값 무변경, 다른 프로젝트 항목·근거 거절, 오래된 revision/업무 상태/근거 제거 거절, 실제 flush 이후 롤백, 프로젝트 잠금 아래 동시 쓰기의 단일 성공, 기존 트랜잭션 필수 조건을 검증합니다. 최종 책임 점검에서 기존 근거 보존을 Handler에서 항목 도메인으로 옮긴 뒤 신규 8개를 다시 실행해 통과했습니다. 이전 고정 AI 교환 fixture는 변경하지 않았으며 이 저장 단위의 fixture를 전체 승인 교환으로 내보내지 않습니다. 상위 승인 기록·권한·검토본/결과 CAS·public 연결과 approval → next comparison export는 아직 남아 있습니다.


AI 소비자 요청으로 4a 저장 단위 export를 추가했습니다. `ProjectComparisonReadyExchangeIT`가 실제 화자 처리/분석 반영/검토본을 만든 뒤, 프로젝트 잠금 아래 항목 쓰기 Handler와 승인 판 증가를 실행하고 기존 Capture 서비스로 전후 요청을 보관합니다. fixture의 승인 판 증가는 상위 전체 승인 API 구현을 뜻하지 않습니다. 확장 PG 검증 1개와 spotlessCheck가 통과했습니다.

산출물은 `/tmp/pro-34-app462-revision-comparison-exchange/{request.json,before-request.json,manifest.json}`이며 같은 바이트를 `src/test/resources/fixtures/project-revision-comparison-exchange/`에 보존했습니다. requestId는 0RJCD833DJR1J, projectId는 0RJCD816C4W3J, 승인 판은 2→3, 항목 0RJCD82DG4W4G는 revision 1→2입니다. 관계 0RJCD82VW4W7N은 끝점을 유지한 current=false 이력으로 남습니다. 다음 비교 요청 SHA-256은 e126bff62868119c1192c99455113d0721274805fbc13191de4182ed8871b219이며 전후 회의 입력은 동일합니다. AI 실행·callback은 소비자 대조 후 별도로 기록합니다.


### 4a 수정 후 비교 callback 수신 교환

AI가 전후 요청 원문을 실제 HTTP+PG에서 실행한 뒤 반환한 after.callback/receipt/terminal-receipt 원문을 `project-revision-comparison-exchange` fixture에 추가했습니다. 기존 성공 비교 HTTP 테스트를 두 교환에 적용해 2개 검증과 spotlessCheck가 통과했습니다. 승인 판 3·항목 revision 2를 포함한 보관 요청을 서버 PG에 복원하고 callback HTTP 두 번 204, 승인 항목의 옛 revision 1/외부 근거/제외 항목 거절, 보관 본문 유지와 늦은 receipt의 실행 소속 보존을 확인했습니다. receipt는 실제 Record Handler로 기록했으며 AI로 다시 전송한 검증은 아닙니다.

서버 산출물은 `/tmp/pro-34-app462-revision-callback-http/{callback.json,server-receipt.json}`입니다. requestId 0RJCD833DJR1J / runId 0RJCES6Z87WB9, callback SHA-256은 9d84306522195aa7baec1da2f64e641ae4454ca1cbc508f9ce4cc6b6b13c307e입니다. AI 원문·서버 export·PG 보관 callback의 바이트가 일치하고 원래 요청도 그대로입니다. 수신 fixture의 승인 항목/관계/근거는 각 0건이며 approvalVersion=3을 유지합니다. 이는 수정 후 요청의 수신 경계 증명이고, 전체 승인 상태를 복원하거나 승인 효과를 다시 적용한 검증은 아닙니다. 제품 코드·wire·기존 동결 교환 파일은 변경하지 않았습니다.


## 4e 승인 효과의 보관 본문 읽기

spec `3eb72dd`의 명시 효과와 생략/해제 구분을 승인 적용용 타입으로 복원합니다. `ProjectApprovalEffectsReader`는 기존 성공 envelope Reader를 재사용하고 보관 result의 additions/updates를 내부 타입으로 변환합니다. 전송 DTO를 application으로 끌어오지 않습니다. 담당/기한 생략은 변경 없음, 명시 null은 해제로 보존합니다. 기존 callback 저장 검증과 의미 판단을 재구현하지 않으며 손상된 보관 형식은 조회 오류로 거절합니다.

`application/dto/ProjectApprovalEffects.kt`는 승인 적용에 필요한 추가/변경/근거와 nullable 값 변경을 표현합니다. `infra/ai/ProjectApprovalEffectsReader.kt`의 private 저장 DTO가 태그·값 형식과 생략을 처리합니다. 실제 동결 callback과 생략/명시 null·잘못된 태그·필수 필드 누락 회귀를 `ProjectApprovalEffectsReaderTest`로 검증합니다. 이 읽기 단위는 선택 없는 자동 적용·새 public 계약·AI wire 변경을 만들지 않습니다. 관련 검사와 spotlessCheck 뒤 사람의 명시 선택 적용을 연결합니다.

4e 효과 Reader와 기존 callback Reader 관련 8개 및 spotlessCheck가 통과했습니다. 실제 동결 성공 callback의 근거 추가를 값 변경 없이 복원하고, 담당·기한 생략과 명시 null·명시 값을 구분했습니다. content/current/taskStatus의 null, 잘못된 값 타입·참조 태그·필수 support 누락은 보관 조회 오류로 거절합니다. public 승인 접수와 사람의 선택 적용은 아직 연결하지 않았으며 기존 callback 원문은 수정하지 않았습니다.

## 4d 최초 승인 기록과 검토본 확정

사용자가 최초 확정과 동일 요청 재전송을 선택했습니다. spec `docs/app-462/approved-knowledge` @ `3eb72dd`의 최초 확정 경계를 구현합니다. 먼저 상위 승인 트랜잭션에서 함께 사용할 저장·재전송 단위를 검증한 뒤 사람의 선택 적용과 public 경로를 연결합니다.

| 파일 | 변경 |
|---|---|
| domain/MeetingApproval.kt, domain/MeetingApprovalResult.kt | 요청 ID·회의 유일성, 승인자/요청과 원래 결과 참조를 보관합니다. 같은 요청의 내용 변경은 충돌로 거절합니다. |
| application/MeetingApprovalRepository.kt, infra/persistence/MeetingApprovalRepositoryImpl.kt | 회의/요청 ID로 승인 기록을 읽고 저장합니다. |
| application/ReadMeetingApprovalReplayHandler.kt | 상위 트랜잭션에서 권한·프로젝트/회의 잠금 후 기존 승인 기록을 대조합니다. 재전송에 이후 프로젝트 판 CAS를 다시 적용하지 않습니다. |
| application/CompleteMeetingApprovalHandler.kt | 상위 프로젝트·검토본 잠금 아래 판 증가·검토본 확정·승인 기록을 저장합니다. 항목/관계 적용과 같은 트랜잭션을 요구합니다. |
| analysis/domain/MeetingReview.kt | 최초 승인 요청 ID를 보존하고 확정 후 add/replace를 도메인에서 거절합니다. |
| V57__meeting_approvals.sql | 승인 기록과 검토본 확정 표시를 추가합니다. origin/dev 최댓값은 V45, 현재 PRO 단위는 V56까지이므로 충돌 없이 V57을 사용합니다. 과거 확정 사실을 합성하지 않습니다. |
| application/MeetingApprovalStorageIT.kt | 실제 PG에서 최초 기록·같은 요청/변경 요청·다른 요청의 재확정·권한 거절·확정 후 편집 거절·실제 flush 이후 롤백과 동시 최초 승인을 검증합니다. |

기존 item/relation Writer와 상위 RR 트랜잭션을 공유하고 별도 pool·worker·outbox를 만들지 않습니다. 새 기록은 롤백 시 보존할 원본이 아니라 같은 트랜잭션의 결과이며, 배포 되돌림 시 이미 저장한 승인 기록과 확정 표시를 삭제하지 않습니다. 공개 계약의 DTO/DocsTest와 사람의 명시 선택 적용은 이 저장 검증 뒤 이어 작성합니다.

검증: `./gradlew -Pkotlin.daemon.jvmargs=-Xmx2g test --init-script /tmp/app462-junit-only.init.gradle --tests '*MeetingApprovalStorageIT' --tests '*WriteApprovedKnowledge*IT' --tests '*ReadMeetingApprovalBasisHandlerIT'` 및 `./gradlew spotlessCheck`. 전체 관문은 승인 API 연결 후 한 번 수행합니다.

4d 저장 단위와 기존 CAS/Writer 관련 PG 28개 및 spotlessCheck가 통과했습니다. 새 6개는 최초 기록/현재 판 변경 뒤 동일 응답, 확정 후 추가·수정 거절, 다른 요청 ID/다른 선택 거절, 재전송 권한 재확인, 실제 flush 뒤 기록·항목·판·확정 표시 롤백, 동시 최초 요청의 단일 확정을 확인합니다. 이 저장 테스트는 합성 승인 결과로 최종 기록 경계를 검증하며 비교 효과 선택·필수 회의 관계 성공·public 승인 API를 증명하지 않습니다.

## 4c 명시한 승인 관계의 저장 경계

spec `docs/app-462/approved-knowledge`의 `projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-462/spec.md` @ `691556f`에 정한 정확한 끝점 판·현재성·근거 소속을 관계 저장 시에도 지킵니다. 재확정 정책과 독립적인 저장 단위이며 public 승인 접수나 사람의 선택 완료를 대신하지 않습니다.

| 파일 | 현재 | 변경 |
|---|---|---|
| application/WriteApprovedKnowledgeRelationHandler.kt | 없음 | 상위 프로젝트 잠금 트랜잭션 아래 양 끝점의 실제 project/revision/current와 근거 소속을 대조한 뒤 명시한 관계를 저장합니다. |
| domain/ApprovedKnowledgeRelation.kt | 내부 require 기반 형식 검사 | 정상 승인 입력으로 발생할 수 있는 잘못된 관계 값은 전용 BaseException으로 거절합니다. 열린 kind·표시 이름·정의 버전·조건을 보존합니다. |
| application/exception/ProjectKnowledgeRelationInvalidException.kt | 없음 | 잘못된 관계 값의 400 기본 매핑입니다. 소속·판 충돌은 기존 ProjectKnowledgeConflictException을 사용합니다. |
| application/WriteApprovedKnowledgeRelationHandlerIT.kt | 없음 | 다른 프로젝트/오래된 판/비현재 끝점/외부 근거를 거절하고, 항목 쓰기와의 원자적 롤백·명시한 새 판 연결·필수 상위 트랜잭션을 실제 PG로 확인합니다. |

Handler는 생성된 도메인 관계를 받아 저장 사실만 대조합니다. DTO 형식과 TSID 파싱을 복제하거나 kind별 의미 검증을 추가하지 않습니다. 기존 repository를 사용하며 새 schema·API·pool·이벤트는 없습니다. 승인 요청 멱등은 상위 유스케이스 책임으로 남기며 같은 관계를 자동 병합하지 않습니다.

검증은 기존 JUnit 선택 init을 사용한 `./gradlew -Pkotlin.daemon.jvmargs=-Xmx2g test --init-script /tmp/app462-junit-only.init.gradle --tests '*WriteApprovedKnowledgeRelationHandlerIT' --tests '*WriteApprovedKnowledgeItemHandlerIT'`와 `./gradlew spotlessCheck`입니다. DB 변경이 없어 이 단위 revert로 복구할 수 있습니다. 전체 build는 최종 승인 연결의 마지막 관문에서 수행합니다.

4c 신규 관계 저장 PG 6개와 기존 항목 저장 PG 8개, spotlessCheck가 통과했습니다. 열린 관계 값 보존·업무 상태 무변경, 양 끝점의 프로젝트/현재성/정확한 revision, 외부 근거 거절, 새 판 연결과 과거 관계 보존, 실제 flush 뒤 전체 롤백, 상위 트랜잭션 필수를 확인했습니다. 이 Handler는 상위 승인 트랜잭션의 권한·프로젝트 잠금·판 검사를 전제로 하며 사람의 선택·승인 기록·멱등 접수·public API를 구현한 것은 아닙니다. schema·wire·동결 교환 fixture는 변경하지 않았습니다.

## 4b 승인 직전 비교 근거의 잠금과 CAS

이 단위는 spec 691556f의 승인 근거 대조를 구현합니다. 재확정 정책과 관계/효과 검토 저장이 닫히기 전 public 승인 접수 및 완료 기록은 연결하지 않습니다. 이 선행 검사는 자체 승인 쓰기가 없으므로 재확정 정책과 독립적입니다.

| 파일 | 현재 | 변경 |
|---|---|---|
| application/dto/MeetingApprovalBasisCommand.kt | 없음 | 권한 주체·범위와 명시한 설명/승인/검토/비교 실행·결과 판의 내부 명령 |
| application/ReadMeetingApprovalBasisHandler.kt | 없음 | 상위 RR 트랜잭션 필수, 프로젝트→회의→검토본→비교 요청 잠금, 권한/소속 및 판 대조 |
| infra/ai/ProjectComparisonApprovalReader.kt | 없음 | 보관 callback의 성공 여부 및 run/input/result 판 복원. 실패/미수신은 충돌, 손상된 본문은 조회 오류 |
| infra/ai/ProjectComparisonRequestReader.kt | 보관 참조 범위 읽기 | 전송 envelope를 제외한 입력 JSON의 저장 사실 동등성 대조 |
| application/ReadMeetingApprovalBasisHandlerIT.kt | 없음 | 빈 회의의 실제 Capture/보관 결과로 현재 근거 확인, 오래된 판/원본/권한/실패/손상 거절과 무변경 |

기존 Writer로 같은 읽기의 원본을 직렬화한 뒤 Reader에서 inputs만 대조합니다. 서버 의미 계산이나 AI hash를 만들지 않습니다. 성공 callback이 있어도 명시한 결과 판과 실제 입력이 달라지면 통과시키지 않습니다. 입력 비교를 통과했다는 사실만으로 필수 회의 관계·사람의 검토 완료를 합성하지 않습니다.

검증은 `./gradlew -Pkotlin.daemon.jvmargs=-Xmx2g test --init-script /tmp/app462-junit-only.init.gradle --tests '*ReadMeetingApprovalBasisHandlerIT' --tests '*CaptureProjectComparisonRequestServiceIT' --tests '*ProjectComparisonCallbackExchangeApiTest'`와 `./gradlew spotlessCheck`입니다. 임시 init은 기존 JUnit 관련 검사만 선택하며 커밋하지 않습니다. public 계약과 DB schema 변경이 없는 단위라 전체 build/계약 생성은 반복하지 않습니다. 전체 승인 연결 이후 마지막 관문을 수행합니다.


4b 관련 PG·HTTP 12개가 통과한 뒤 검토 편집과의 잠금 유지 fixture를 추가했습니다. 최종 신규 PG 8개는 설명/승인/검토/실행/결과 판 충돌, 전사 추가, 전송 주소 제외, 시작자 권한, 미수신/실패/손상 및 필수 nullable 누락·숫자 상태 거절, 상위 트랜잭션 필수 및 반환 후 잠금 유지를 검증합니다. 결과 Reader의 내부 DTO가 보관 형식 불변식을 검사하고 Handler는 현재 저장 사실과 판만 대조합니다. 필수 회의 관계와 사람의 관계/효과 선택, 멱등 승인 기록·실제 적용·public 접수는 이 선행 검증의 완료 범위가 아닙니다. 재확정 정책에 대한 사용자 답변은 아직 없으며 최초 확정만 허용한다는 제안도 확정하지 않았습니다. 삭제 정책·AI wire·동결 교환 원문은 그대로입니다.


## 독립 조회 단위 — 액션 아이템 제한 문맥 조회 (2026-09-09)

승인 흐름과 분리해 `feature/app-462-action-context-read`에서 구현합니다. 승인 API 잔여 범위와 합쳐 완료로 표시하지 않습니다.

1. `ActionContextQueryDao`/`Impl` — 직접 인용 ID 조회와 note/sequence 범위의 주변 조회. SQL limit, 본문 maxCharacters+1 projection, 발화별 지정 → 라벨 지정 우선순위 join.
2. `ReadActionContextService` — 권한·소속·검토 항목 exact revision·포함된 ACTION_ITEM 대조, code point 예산, 주변 prefix 잘림. RR 읽기 하나.
3. `ActionContextController`/`Request`/`Response` — Bean Validation과 TSID 변환, required nullable 항상 직렬화, history/meetingTime은 제공 불가 null.
4. 공통 오류 — `ACTION_CONTEXT_CONFLICT`(409)·`ACTION_CONTEXT_LIMIT_EXCEEDED`(422)·`ACTION_CONTEXT_SOURCE_UNAVAILABLE`(503), 그리고 기존 검토 경로에도 적용되는 `MEETING_REVIEW_NOT_FOUND`(404).
5. 검증 — `ActionContextControllerApiTest`·`ReadActionContextServiceIT`·`ActionContextControllerDocsTest`. export는 `APP462_ACTION_CONTEXT_EXPORT_DIR`가 있을 때만 씁니다.

계약 미러는 docs `docs/app-462/action-context-read` 브랜치의 spec 절 "액션 아이템 제한 문맥 조회"와 `openapi3-server.yml`(59경로)입니다.


## 승인 public API — 회의 단위 확정 (2026-09-09)

조각 다섯 개(`ReadMeetingApprovalReplayHandler`·`ReadMeetingApprovalBasisHandler`·`WriteApprovedKnowledgeItemHandler`·`WriteApprovedKnowledgeRelationHandler`·`CompleteMeetingApprovalHandler`)를 한 트랜잭션에서 잇는 유스케이스 하나를 만듭니다. 새 표·마이그레이션은 없습니다.

**요청 모양은 AI 비교 결과와 같습니다.** 사람이 비교 제안 중 고른 것을 `relations`·`updates`·`additions` 그대로 돌려보냅니다. 기존 presentation DTO(`ProjectComparisonResultRequest.Relation`·`ProjectApprovalUpdateRequest`·`ProjectApprovalAdditionRequest`)로 형식을 검사하고, 생략/명시 null 은 `ProjectApprovalEffectsReader` 를 원문 JsonNode 로 다시 읽어 보존합니다. 서버는 AI 가 제안한 것인지 대조하지 않습니다 — 실제 참조·근거·판만 검증합니다.

순서 (각 단계가 앞 단계의 결과를 씁니다):

1. `ProjectApprovalEffectsReader` 에 `readEffects(JsonNode)` 를 분리합니다. `read(body)` 는 그것을 `result` 노드로 부릅니다.
2. application dto: `ApproveMeetingReviewCommand`(basis + requestId + 원문 + relations + `ProjectApprovalEffects`), `MeetingApprovalRelation`, `MeetingApprovalReference(type, reference)`.
3. `ApproveMeetingReviewService` (RR 트랜잭션 하나):
   - replay → 있으면 저장 결과 반환
   - basis CAS → 프로젝트·회의·검토본·비교 요청 잠금
   - 판정 완료 검사: 포함된 검토 항목 집합 == additions.source ∪ updates.support 의 검토 참조 집합, 중복 없음. 아니면 409
   - 근거: 인용 segmentId 는 회의 원본 발화에 있어야 하며(아니면 409) `ApprovedKnowledgeEvidence` 로 저장. 같은 segment 는 이 승인 안에서 한 번만 만듭니다
   - additions → 새 승인 항목(kind·content 는 검토 항목, ACTION_ITEM 은 taskStatus OPEN, 담당·기한은 요청 값 우선 아니면 검토 값)
   - updates → 기존 항목 values 에 근거 추가·명시 변경을 합쳐 `WriteApprovedKnowledgeItemHandler`. 결과 revision 을 support 의 검토 참조와 대상 참조 둘 다에 매핑
   - relations → REVIEW 끝점은 매핑으로, APPROVED 끝점은 같은 승인에서 판이 오른 경우 새 판으로 해소. `WriteApprovedKnowledgeRelationHandler`
   - `CompleteMeetingApprovalHandler` → 승인 판 증가·승인 기록·검토본 동결
4. presentation: `MeetingApprovalRequest`(+Reader)·`MeetingApprovalResponse`·`ApproveMeetingReviewController` `POST /v1/notes/{noteId}/approval`. 요청자는 cookie principal, 원문 문자열을 멱등 대조에 그대로 씁니다.
5. 검증: `ApproveMeetingReviewServiceIT`(실제 PG: 최초 승인·재전송·판정 누락/중복·인용 불일치·같은 승인 안 판 상승 관계), `ApproveMeetingReviewControllerApiTest`(200·409·403), `ApproveMeetingReviewControllerDocsTest`.

안 하는 것: 접수 경합 재시도 wrapper(최초 확정 경합은 409 로 끝내고 클라이언트가 다시 읽습니다), 재확정, 삭제 정책, 요약 자동 생성.
