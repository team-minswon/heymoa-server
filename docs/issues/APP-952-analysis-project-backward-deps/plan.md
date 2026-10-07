# 분석의 프로젝트 후방 의존 해소 — 읽기 포트 · 만료 정리 · 검토본 확정 경계 — 구현 기록

- 이슈: APP-952 (PRO-57-I14). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I14-review-approval-boundary.md`
- 기준: 프로젝트 브랜치 `d21e35c3`([APP-945]). 이동이 아니라 코드 변경이다

## 확정 경계 (spec 역할)

`ApproveMeetingReviewHandler` 한 `REPEATABLE_READ` 트랜잭션이 바꾸는 범위는 다음 순서다.

1. 검토본 읽기(분석 `MeetingReviewRepository`·`MeetingReviewSuggestionHandler`) — 프로젝트 → 분석
2. 프로젝트 지식 쓰기(할 일 승격·노드 종료·관계) — 프로젝트
3. 승인 기록(`RecordMeetingApprovalHandler`) — 프로젝트
4. 이벤트 발행(`ProjectKnowledgeChangedEvent`) — 커밋 뒤 계기

**소속은 프로젝트다.** 유스케이스 전체가 이미 `project/application` 에 있고 분석은 읽기 대상일 뿐이다. 프로젝트 → 분석은 허용 방향이라 포트로 가르지 않았고, `UNITS` 로 묶지도 않았다. 영속 분리(I40)가 묶음 단위를 정할 때 확정은 프로젝트 쪽 입력이다. 선언은 `BoundaryRuleTest` KDoc 과 rule `architecture` 의 「회의 검토본 확정은 프로젝트 소속입니다」에 적었다. 확정 규칙·승인 충돌 판정·격리 수준·재시도(`ApproveMeetingReviewService`)는 안 건드렸다.

## 변경

| 분석 쪽 | 전 | 후 |
|---|---|---|
| `ReadMeetingAnalysisSourceHandler` | `ProjectRepository` | `shared` 의 `ProjectReader`(APP-994). 읽는 값 `workspaceId`·`approvalVersion` 이 `ProjectView` 에 이미 있어 포트 값은 안 늘렸다 |
| `ReceiveMeetingAnalysisCallbackService` | `ProjectKnowledgeRepository.findNode/findTask` | 분석 소유 포트 `ProjectKnowledgeReader.hasNode/hasTask` |
| `ReplacementTargetHandler` | `ProjectKnowledgeQueryDao.nodeOrigins` | `ProjectKnowledgeReader.nodeOrigins` |
| `RecordExpiredAnalysisRequestsHandler` | 프로젝트 요청 저장소·`ProjectAnalysisLifecycleLog` 직접 | 분석 소유 포트 `ProjectAnalysisExpiryRecorder.record(now): Int` |

구현은 프로젝트 `application`: `ProjectKnowledgeReaderImpl`, `RecordExpiredProjectAnalysisRequestsHandler`. 새 파일 네 개(포트 둘·구현 둘)이고 새 의존성은 없다.

## 판단 근거

- **만료 정리를 두 핸들러로 쪼개지 않고 포트로 풀었다.** 쪼개면 스케줄러가 두 트랜잭션을 돌려 회의 몫과 프로젝트 몫이 따로 커밋된다 — 동작 변경이다. 포트는 기존 `@Transactional` 에 참여하므로 한 커밋 그대로다. 프로젝트 몫의 수명주기 로그(`ProjectAnalysisLifecycleLog`)는 로거를 선언한 클래스라 옮기지 않았고, 호출만 프로젝트 구현이 한다. 카운터(`AnalysisRequestMetrics`)는 분석 쪽에서 `afterCommit` 으로 올린다.
- **로그·카운터 순서가 아주 조금 달라진다.** 전: 회의·프로젝트 DB 처리 → 회의 로그/카운터 → 프로젝트 로그/카운터. 후: 회의 DB 처리 → 회의 로그/카운터 → 프로젝트 DB 처리+프로젝트 로그 → 프로젝트 카운터. DB 처리 순서(회의 → 프로젝트)와 `afterCommit` 등록 순서·로그 문구·레벨·키는 같다. 로그 줄은 같은 틱 안에서 순서만 한 칸 달라질 수 있다.
- **읽기 포트도 호출자 트랜잭션에 참여한다.** 포트 구현에 `@Transactional` 을 달지 않았다. 입력 조립은 `CaptureMeetingAnalysisRequestHandler`(`REPEATABLE_READ`·`REQUIRES_NEW`) 안에서, 콜백 검증은 `ReceiveMeetingAnalysisCallbackService` 의 `@Transactional` 안에서 불리므로 격리와 스냅샷이 그대로다. `ProjectReaderImpl` 은 `ProjectJpaRepository.findByIdOrNull` 이라 같은 영속성 컨텍스트를 쓴다.
- 포트 반환은 `Boolean`(`hasNode`·`hasTask`)이다. 호출자는 존재만 보고, 엔티티·`MeetingReviewItemRecord` 를 분석 application 에 끌어오지 않으려는 것이다.

## 테스트

- `ReceiveMeetingAnalysisCallbackServiceIT` 가 서비스를 직접 생성자로 만든다 — 인자 타입이 바뀌어 `ProjectKnowledgeReader` 를 주입받아 넘기게 고쳤다. 단언은 안 바꿨다
- 새 테스트·새 Spring 컨텍스트 없음. 기존 `RecordExpiredAnalysisRequestsHandlerIT`·`ReplacementTargetHandlerIT`·`ReceiveMeetingAnalysisCallbackServiceIT`·`ApproveMeetingReviewServiceIT`·확정 인수 테스트가 그대로 같은 단언으로 돈다

## 허용 목록

`backward-imports.txt` 에서 분석 → 프로젝트 `application` 5줄 삭제(`ReadMeetingAnalysisSourceHandler` 1, `ReceiveMeetingAnalysisCallbackService` 1, `RecordExpiredAnalysisRequestsHandler` 2, `ReplacementTargetHandler` 1), 더한 줄 없음.

## 충돌이 날 만한 파일

- `src/test/resources/boundary/backward-imports.txt`, `harness/rules/architecture.md` — 형제 이슈도 줄을 지우거나 더한다
- `RecordExpiredAnalysisRequestsHandler.kt` — APP-972(I50)가 같은 파일(수명주기 로그)을 바꾼다. 이 이슈는 프로젝트 몫 세 줄을 포트 호출 하나로 바꿨다
- `BoundaryRuleTest.kt` — KDoc 만 더했다

## 증거와 남은 위험

| 완료 기준 | 결과 |
|---|---|
| `rg -l 'import com[.]heymoa[.]project' src/main/kotlin/com/heymoa/analysis/application src/main/kotlin/com/heymoa/analysis/domain` | 결과 없음 |
| `./gradlew spotlessCheck build` | 통과(7m09s, 이어 `cleanTest build` 4m51s 통과) |
| 계약 해시(`contract.sh`, `clean openapi3` 후) | `openapi3.yml`·`asyncapi.yml` 모두 차이 없음 |
| 테스트 목록(`test-results.sh compare`, 전체 build 직후) | 기준에서 빠지거나 이름이 바뀐 것 0건. 늘어난 것은 프로젝트 브랜치의 앞선 이슈가 더한 테스트이고 이 이슈는 더하지 않았다 |
| 리스너 처리 시점 / 인벤토리 | 이 이슈가 만든 차이는 새 빈 둘(`projectKnowledgeReaderImpl`, `recordExpiredProjectAnalysisRequestsHandler`)뿐. 나머지 차이(예: `TranscriptionProperties` 위치)는 앞선 이슈 몫 |
| `EventListenerTimingBaselineTest` | build 에서 통과 |

**주의.** `inventory.sh`·`contract.sh build`(clean)는 `build/test-results` 를 지우거나 덮으므로 `test-results.sh compare` 를 먼저 돌렸다. 첫 `clean openapi3` 한 번은 도구 시간 제한으로 끊겨 다시 돌렸고 통과했다(테스트 실패 아님).

## 남은 위험

- 로그·카운터 호출 순서가 한 칸 다르다(위 판단 근거). 대시보드·알림이 읽는 문구·키·로거 이름은 그대로다(`ProjectAnalysisLifecycleLog` 안 옮김)
- APP-972 와 `RecordExpiredAnalysisRequestsHandler.kt` 병합 충돌 가능
