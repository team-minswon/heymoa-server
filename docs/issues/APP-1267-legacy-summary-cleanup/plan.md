# 옛 요약 호환 응답 추가 순서

- 이슈: [APP-1267](https://linear.app/minswon/issue/APP-1267)
- spec: docs `docs/app-1267/legacy-summary-cleanup:projects/PRO-36-프로젝트-맥락-연결/spec/APP-1267/spec.md` @ `790647b`
- 프로젝트 브랜치: 없음. 이미 dev에 배포된 PRO-36의 후속 호환 변경이며 현재 레포의 dev 기반 PR 규칙을 따른다.
- APP 브랜치: `feature/app-1267-legacy-summary-cleanup` ← `origin/dev`
- 병합: APP → dev PR. 이번 요청은 PR 작성까지이며 병합·배포는 하지 않는다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 기존 소비자와 충돌하는가 | 공용 요약 DTO의 기존 필드를 유지하고 memberships만 추가한다. 기존 members의 의미도 바꾸지 않는다. |
| 실측 | Agent 의존을 재현했는가 | AI dev 파서에서 sentences 생략 오류를 확인했다. AI의 별도 app-1267 워크트리에서 생략 허용 수정 중이므로 pair는 그 소스로 검사한다. |
| 경계 | 호출자와 더블을 확인했는가 | 공개·내부 Controller가 같은 DTO를 사용한다. Factory 단위·공유 문서 descriptor·양쪽 DocsTest를 함께 변경한다. 원문 리더·DB·Agent 권한·저장 모델은 변경하지 않는다. |
| 되돌리기 | DB 복구가 필요한가 | 읽기 조립과 응답 추가뿐이다. 호환 서버 변경을 되돌릴 수 있으며 DB 역이관은 없다. |
| 사람에게 물은 것 | 열린 질문이 이번 PR을 막는가 | 사용자가 구현·PR과 배포 전 pair를 요청했다. 운영 유예·배포 SHA·큐 drain·채팅 정책 질문은 후속 제거 단계 조건이므로 이번 추가 PR에서 추정해 닫지 않는다. |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| core의 MeetingReviewSummaryFactory | 옛 전문은 sentences에만 있다 | 옛 전문을 description에도 보존한다 |
| core의 MeetingReviewSummary | 주·보조 소속이 분리돼 있다 | 기존 목록을 그대로 보존하며 병행 memberships를 계산한다 |
| api의 MeetingReviewSummaryResponse | 공개·내부 공용 DTO | memberships를 presentation DTO로 직렬화한다 |
| FactoryTest·공유 요약 문서화·양쪽 DocsTest | 기존 형식 조립·직렬화 검사 | 신구 전문·소속 우선순위·중복·빈 목록과 기존 필드 유지 검사 |
| docs 미러 | 생성 REST 계약 사본 | clean 생성 결과의 변경 요약 계약을 반영하는 별도 docs PR |

## 순서

### 1. 호환 조립과 계약 추가

- 기존 주 소속을 먼저, 기존 보조 소속을 나중에 담고 중복은 주 소속을 우선한다. 불필요한 DB 조회나 저장을 추가하지 않는다.
- 검증: `./gradlew :core:test --tests '*MeetingReviewSummaryFactoryTest' :api:test --tests '*MeetingReviewControllerDocsTest' --tests '*InternalAnalysisAgentControllerDocsTest'`
- 되돌리기: 코드 변경을 revert하면 기존 조립으로 복구된다.

### 2. 생성 계약과 소비자 pair

- `./gradlew clean openapi3` 후 공개·내부 응답 스키마를 확인한다. 생성물 자체는 커밋하지 않는다.
- 서버에서 직렬화한 신구 요약을 변경 중인 AI 파서로 읽어 원문 보존을 확인한다. Web의 현행·변경 소비자는 실제 확인 가능한 범위를 구분한다.
- docs 미러는 공유 체크아웃을 건드리지 않는 별도 worktree·PR에 담고 server PR에 연결한다.
- 되돌리기: 소비자가 전환되기 전에는 호환 추가 변경만 되돌리면 된다.

## 마지막 관문

`./gradlew spotlessCheck build`를 전체 실행하고 code-review 규칙으로 diff와 연결 코드를 검토한다. 실제 실행 결과·pair 종류·미확인 운영 동작을 PR에 구분한다.

## 안 하는 것

옛 응답 필드 제거, DB 마이그레이션·백필, 프로젝트 생성 코드 제거, heartbeat 정책 변경, 실제 모델 호출, 운영 배포. 이들은 APP-1267의 후속 단계로 남기며 이번 PR로 이슈 전체를 완료 처리하지 않는다.
