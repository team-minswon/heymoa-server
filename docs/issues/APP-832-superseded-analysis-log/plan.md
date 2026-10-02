# 밀린 프로젝트 분석 요청의 404 구분 — 구현 순서

- 이슈: [APP-832](https://linear.app/minswon/issue/APP-832)
- spec: docs `origin/docs/app-832/superseded-analysis-log:projects/_미분류/APP-832/spec.md` @ `1275cc0`
- 프로젝트 브랜치: 없음
- APP 브랜치: `refactor/app-832/superseded-analysis-log` ← `dev`
- 병합: APP → `dev` PR 하나를 squash 로 병합한다. 프로젝트 브랜치가 없어 PRO → integration 단계는 없다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. `contracts/specs/openapi3-server.yml` 의 `GET /internal/v1/project-analyses/{requestId}` 설명이 "요청이나 그 프로젝트가 지워졌거나 같은 프로젝트·같은 목적의 새 요청에 밀렸으면 404(`PROJECT_ANALYSIS_REQUEST_NOT_FOUND`)" 로 두 경우를 이미 같은 코드로 적고 있다. 응답 코드·상태·본문이 그대로라 계약 파일은 바뀌지 않는다. ai 는 `project_requests.py` 의 `REQUEST_GONE` 이 이 코드를 "삭제" 로 읽고 그 밖의 404 는 재수신하는데, 코드가 같으므로 ai 동작이 바뀌지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 157건은 08:47 KST 버스트 15분 구간 Loki 에서 `GlobalExceptionHandler` INFO 와 ai `project_analysis_queue` INFO 를 각각 센 값이다. 응답 본문 메시지는 `AppErrorType`, 로그 메시지는 `e.message` 에서 온다는 것은 `GlobalExceptionHandler` 의 `line` 조립을 읽어 확인했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `ProjectAnalysisRequestNotFoundException` 의 사용처는 `GetProjectAnalysisRequestBodyService` 두 곳과 `GlobalExceptionHandler` 매핑, 시험 두 곳(`GetProjectAnalysisRequestBodyServiceTest`, `InternalProjectAnalysisControllerDocsTest`)이다. 매핑 누락은 `BaseExceptionMappingTest` 가 소스 훑기로 잡는다. 마이그레이션은 없다 |
| 되돌리기 | 복구 비용은 얼마인가 | 코드만 바뀐다. 직전 이미지 태그로 ECS 태스크 정의를 되돌리면 끝나고 데이터가 바뀌는 단계가 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문은 없다. 로그 수준은 spec 이 INFO 유지로 정했다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/project/application/exception/ProjectAnalysisRequestSupersededException.kt` | (신규) | `BaseException` 을 잇고 "더 새 요청에 밀려 처리하지 않습니다" 의 뜻을 메시지로 든다. 기존 `ProjectAnalysisRequestNotFoundException` 과 같은 패키지 |
| `src/main/kotlin/com/heymoa/project/application/GetProjectAnalysisRequestBodyService.kt` | 요청 없음과 밀림이 같은 예외 | 밀림(`findLatestByProjectIdAndPurpose` 판정)만 새 예외, 요청 없음은 기존 예외 |
| `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt` | `ProjectAnalysisRequestNotFoundException` 만 `PROJECT_ANALYSIS_REQUEST_NOT_FOUND` 로 매핑 | 새 예외를 같은 `AppErrorType` 으로 매핑하는 줄 하나 추가 |
| `src/test/kotlin/com/heymoa/project/application/GetProjectAnalysisRequestBodyServiceTest.kt` | 밀림과 요청 없음 모두 `ProjectAnalysisRequestNotFoundException` 을 기대 | 밀림은 새 예외, 요청 없음은 기존 예외를 기대 |
| `src/test/kotlin/com/heymoa/project/presentation/api/InternalProjectAnalysisControllerApiTest.kt` | 최신 행을 고르는 쿼리와 404 응답을 실제 DB 로 본다. 밀린 요청의 404 가 `PROJECT_ANALYSIS_REQUEST_NOT_FOUND` 인 것을 이미 고정한다 | 바꾸지 않는다. 같은 응답 코드를 이 시험이 그대로 지키는 것이 변경의 안전망이다 |
| `src/test/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandlerLevelTest.kt` | 예외 종류별 로그 수준 시험 | 새 예외가 INFO 이고 로그 줄에 예외 이름과 메시지가 실리는 것을 추가 |

`BaseExceptionMappingTest` 는 소스를 훑어 자동으로 새 예외를 대상에 넣으므로 고치지 않는다. 매핑을 빼먹으면 이 시험이 빨갛게 된다.

## 순서

### 1. 새 예외와 서비스 분기

- 바꾸는 것: `GetProjectAnalysisRequestBodyServiceTest` 에 밀림이 새 예외를 던지고 요청 없음은 기존 예외를 던지는 기대를 먼저 쓰고 빨간 것을 본 뒤, 새 예외와 서비스 분기를 추가한다. 이 단계 직후에는 `GlobalExceptionHandler` 가 새 예외를 모르므로 `BaseExceptionMappingTest` 가 빨갛다 — 다음 단계에서 닫는다
- 검증: `./gradlew test --tests 'com.heymoa.project.application.GetProjectAnalysisRequestBodyServiceTest'`
- 되돌리기: 이 커밋과 2단계를 함께 revert 해야 한다. 1단계만 되돌리면 매핑이 존재하지 않는 예외를 가리킨다

### 2. 핸들러 매핑과 응답·로그 시험

- 바꾸는 것: `GlobalExceptionHandlerLevelTest` 에 기대를 먼저 쓰고 빨간 것을 본 뒤 `GlobalExceptionHandler` 에 매핑 한 줄을 추가한다
- 검증: `./gradlew test --tests 'com.heymoa.common.presentation.api.BaseExceptionMappingTest' --tests 'com.heymoa.common.presentation.api.GlobalExceptionHandlerLevelTest' --tests 'com.heymoa.project.presentation.api.InternalProjectAnalysisControllerApiTest' --tests 'com.heymoa.project.presentation.api.InternalProjectAnalysisControllerDocsTest'`
- 되돌리기: 1·2단계를 같이 revert 한다

## 마지막 관문

`./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. 응답이 같으니 `contracts/specs/openapi3-server.yml` 의 변경이 없어야 하므로 `./gradlew clean openapi3` 결과가 docs 사본과 같은지도 본다. server 는 PR 을 쓰지만 CI 는 `bootJar` 만 돌려 시험이 꺼져 있어(`CI_TESTS` 변수) 머지 전 로컬 `build` 가 시험의 유일한 관문이다.

## 안 하는 것

- heymoa-ai 변경, 오류 코드·HTTP 상태 변경.
- 밀림 판정 기준(`created_at` 순) 변경.
- 밀림 로그를 DEBUG 로 낮추는 것: 구분한 뒤 필요하면 후속.
- 요약 접수 경합의 로그 수준: [APP-831](https://linear.app/minswon/issue/APP-831).
