# 공용 계층 이동 3 — analysis · project · agent 도메인 — 구현 기록

- 이슈: APP-963 (PRO-57-I26)
- 선례: APP-958·APP-951·APP-973 `plan.md` — 같은 방식(`git mv`, 패키지·내용 불변, 컴파일 결과로 확정)

## 규모 — 커밋 둘 (대상 342 > 250)

`domain`·`application` 의 `.kt` 에서 `realtime-owned.txt` 와 이미 core 인 것을 뺀 값을 이동 전에 센 값이다. 이 다섯 도메인에는 realtime 소속 파일이 없었다(342 전부 이동).

| 커밋 | 도메인 | 이동 |
|---|---|---|
| 3-1 | analysis 107 · project 110 | 217 |
| 3-2 | agentchat 77 · agentcontext 12 · agentdelegation 36 | 125 |

`BoundaryRuleTest.LAYER_ORDER` 의 아래→위 순서(analysis → project → agentchat → agentcontext → agentdelegation)로 나눴다. 각 커밋은 쌓은 상태에서 `:core:build` 와 전체 `spotlessCheck build` 를 따로 통과했다.

## 바뀐 것

- 이동 342개: `git mv src/main/kotlin/com/heymoa/… core/src/main/kotlin/com/heymoa/…`, 패키지·내용 불변.
- 내용 변경 1곳(3-1): `src/main/kotlin/com/heymoa/analysis/infra/ai/MeetingAnalysisPayloadFactory.kt` — `MeetingAnalysisSource.Diarization` 이 core 로 가서 공개 프로퍼티의 스마트 캐스트가 막혀 `val diarization = facts.diarization` 로 받는다(동작 동일).
- `core/build.gradle.kts` 변경 없음 — 새 라이브러리 요구가 없었다.
- `harness/rules/architecture.md`·`AGENTS.md` 모듈 절.

## 판단

- **조립에 남긴 파일: 없음.** 이동 대상 중 `infra` 를 import 하는 파일이 없어 `core-infra-imports.txt` 가 새로 걸리지 않았다. 조립 모듈의 `application/` 에 남은 것은 transcription 17(realtime 소속, APP-1001)과 `workspace/application/InvitationEmailConsumer.kt`(APP-951 에서 남긴 SES 예외 소비자) 뿐이다. `domain/` 은 transcription 의 realtime 소속 2개만 남는다.
- **허용 목록**: `backward-imports.txt` 의 q-join 11줄(`infra/persistence` 의 Q 클래스 교차 조인, 영속 구현을 옮기는 I27 이 처리)은 그대로 둔다. 삭제·추가 0줄. 위치만 바뀌어 간선이 사라지지 않는다.
- **로거를 선언한 클래스**는 패키지·이름이 같아 `scope_name` 불변.

## 증거

| 기준 | 결과 |
|---|---|
| `./gradlew :core:build` 단독 | 커밋마다 통과(kover 포함) |
| 전체 `spotlessCheck build` | 커밋마다 통과 |
| rename 만 | 내용이 바뀐 파일은 `MeetingAnalysisPayloadFactory.kt`·`AGENTS.md`·`architecture.md` 뿐 |
| 계약·리스너·인벤토리·테스트 목록 | 아래 「대조」 |

## 대조 (이동 직전 `77daf750` 을 같은 방법으로 빌드한 값 ↔ 이동 후)

| 항목 | 결과 |
|---|---|
| 계약 해시 | 동일: `openapi3.yml 2f7b0792…a7f276`, `asyncapi.yml 56b8892c…b0a53` |
| 테스트 목록 | 3028건 → 동일(감소·개명 0, 실패 0) |
| 리스너 처리 시점 목록(`listeners.sh`) | 동일 |
| 인벤토리 | **두 줄 순서만 다름**(아래) |

인벤토리 차이: `TranscriptAnalysisRunCompletedEvent` 의 `order=2147483647`(기본) AFTER_COMMIT 리스너 둘 — `RequestMeetingAnalysisOnMeetingSettled`(analysis, core 로 이동)와 `TranscriptAnalysisPublishScheduler`(proposal presentation, 조립 모듈에 남음) — 의 #1·#2 가 바뀌었다. 같은 order 의 리스너는 빈 등록 순서로 갈리는데 core 가 별도 jar(모듈)라 조립 모듈의 클래스보다 뒤에 스캔된다. 두 리스너는 서로의 결과를 읽지 않고 각자 자기 executor(`ANALYSIS_DISPATCH_EXECUTOR`·`taskScheduler`)에 일을 얹기만 하므로 동작이 달라지지 않는다. 순서를 되돌리려고 `@Order` 를 더하면 이동 diff 에 내용 변경이 생기고 인벤토리 `order=` 값도 달라져 하지 않았다. 이후 이동에서 같은 종류의 순서 차이가 나올 수 있다(기준선 갱신 여부는 오케스트레이터 판단).

## 설계와 달라진 것

없습니다.

## 남은 위험 · 충돌 가능 파일

- APP-1001(realtime 이전)과 `harness/rules/architecture.md` 모듈 절, `AGENTS.md` 경로 표, `realtime-owned.txt` 가 겹칠 수 있다.
- 병행 브랜치가 이동 대상의 내용을 고치면 rename 감지로 대개 자동 병합된다. 새 경로는 `core/src/main/kotlin/…`.
