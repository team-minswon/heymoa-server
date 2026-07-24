# heymoa-server 커버리지 갭 테스트 보강 — 설계

- Linear: [APP-166](https://linear.app/minswon/issue/APP-166)
- 날짜: 2026-07-24
- 대상: `heymoa-server` (Kotlin/Spring)

## 목표

kover로 실제 커버리지를 측정하고, **미커버 "분기(결정 경로)"** 중 AGENTS §2④가 지정한
핵심 영역(보안 경계·핵심 흐름·동시성·도메인 불변식)을 선별해 테스트로 채운다.
raw-% 사냥이 아니라 **의미 있는 결정 경로**를 채우는 것이 목표다.

## 측정 기준선 (kover 0.9.9, 224 테스트 통과 / 스모크 1건 제외)

| 지표 | 값 |
|---|---|
| Line | 90.9% (4349/4785) |
| Branch | **75.7% (1007/1330)** — 미커버 323 분기 |
| Instruction | 89.0% · Method 90.8% · Class 97.8% |

라인은 이미 건강하다. 가치는 **미커버 323개 분기**에 있고, 이는 §2④의
"분기 흐름·멱등성·엣지·동시성"과 정확히 겹친다.

## 설계 결정 (근거 포함)

### D1. kover를 상시 도입한다 (일회성 아님)
- `build.gradle.kts` plugins에 `org.jetbrains.kotlinx.kover 0.9.9` 등록.
- 근거: 갭 분석은 이번 한 번이 아니라 앞으로도 재측정한다. 리포트 생성은
  재현 가능해야 하고, kover가 그 자연스러운 자리다. Gradle 9.5.1 / Kotlin 2.3.21 호환.

### D2. `elevenLabsSmokeTest`는 리포트에서 제외한다
- 근거: 이 태스크는 `elevenlabs-smoke` 태그의 **실제 ElevenLabs API 호출** opt-in
  테스트로, 자격증명·네트워크 없이는 실패한다(`test`는 이미 이 태그를 excludeTags).
  kover가 기본적으로 모든 `Test` 태스크를 리포트에 묶어 이 태스크까지 끌어와 실패하므로,
  kover 리포트는 실 스위트(=`test`)만 반영하도록 이 태스크를 제외한다.
- 구현: kover DSL로 해당 태스크를 리포트 대상에서 빼거나, 리포트 실행 시
  `-x elevenLabsSmokeTest`. 상시 설정은 DSL 제외를 우선한다(구현 시 실행으로 검증).

### D3. CI PR 커버리지 게시는 하지 않는다 (YAGNI)
- 근거: 이번 작업의 본질은 "갭을 채우는 것"이지 "PR에 숫자를 붙이는 것"이 아니다.
  테스트 실패는 이미 `./gradlew build`가 잡는다. PR 코멘트는 순수 가시성 옵션이며,
  필요해지면 `koverXmlReport` + 코멘트 액션 한 줄로 나중에 추가할 수 있다.
- `koverVerify` 하드 게이트도 두지 않는다 — §2④가 raw-% 강제를 금지한다(DTO·엔티티를
  의도적으로 안 덮는 정책을 임계값이 처벌하게 된다).

### D4. §2④ 렌즈로 갭을 선별한다 — 무엇을 채우고 무엇을 버리는가
사소한 getter/DTO/`$Companion` copy() 합성 분기는 채우지 않는다(§2④ 명시).
아래 Tier만 채운다.

## 채울 갭 (Tier)

### Tier 1 — 보안 경계 (전혀 테스트 없음, 순수 로직, 최우선)
| 클래스 | 미커버 | 채울 결정 경로 |
|---|---|---|
| `HttpCookieOAuth2AuthorizationRequestRepository` | 26분기/49라인 | `normalizeReturnTo` 오픈 리다이렉트 방지(`//`·`\`·null byte·비-`/`·blank→`/`, 정상 경로 통과), serialize→deserialize Base64+JSON 라운드트립, 손상 쿠키→null, `removeAuthorizationRequest`(존재/부재), `loadReturnTo` |
| `OAuth2AuthenticationSuccessHandler` | 8분기/33라인 | `getClientIp`(XFF 존재→첫 IP trim / XFF 없음→remoteAddr), email 누락→예외, name 없음→"Anonymous User" 기본값, returnTo 리다이렉트 URL 조립, 토큰 쿠키 2개 Set-Cookie |

- 테스트 방식: Kotest `DescribeSpec` + `MockHttpServletRequest/Response`(spring-test) +
  성공 핸들러는 mockk로 `OAuth2LoginService`/`AuthCookieWriter`/`AuthProperties` 목킹.
- 보안 경계이므로 §2③ "핵심 흐름"을 넘어 명시적 우선순위.

### Tier 2 — 핵심 흐름 분기 (web APP-116/117 의존 + 동시성)
| 클래스 | 미커버 | 방식 |
|---|---|---|
| `DeclineWorkspaceInvitationService` | 6/6 통째 | IT — 정상 거절 / 이미 처리됨 / 없음 / 권한 |
| `CancelWorkspaceInvitationService` | 3/6 | IT — 정상 취소 / 비-PENDING / 권한 |
| `CreateWorkspaceInvitationService` | 2/10 | IT — 남은 분기(중복 PENDING·비정규 이메일 등) |
| `AcceptWorkspaceInvitationService` | 1/8 | IT — 남은 엣지 1분기 |
| `NoteSharedChatLockHandler` | 5/16 | 락 획득/충돌 분기 (기존 IT 패턴 보강) |
| `TranscriptionSessionLifecycleHandler` | 7/24 | 세션 수명주기 상태 분기 |
| `TranscriptionSession`(도메인) | 6/20 | 상태 전이 불변식 단위테스트 |

- 기존 패턴 재사용: `AcceptWorkspaceInvitationServiceIT`, `AbstractIntegrationTest`.
- 초대 4종은 web APP-116/117이 실제 소비하는 경로 — 실질 회귀 가치가 크다.

### Tier 3 — 순수 코덱·도메인 불변식 (값싼 분기 승리)
| 클래스 | 미커버 | 방식 |
|---|---|---|
| `ElevenLabsRealtimeMessageCodec` | 5/26 | 인코딩/디코딩 분기 단위테스트 |
| `OAuthStateCodec` | 4/14 | state 인코딩/검증/손상 입력 단위테스트 |
| `NoteSharedChatMessage`(도메인) | 18/47 | 메시지 생성/역할/불변식 |
| `AgentChat`(도메인) | 7/20 | 상태 전이 불변식 |
| `AgentChatMessage`(도메인) | 6/23 | 메시지 불변식 |

## 의도적 비범위 (과한 테스트 회피)
- `TranscriptionStreamHandler`(37분기), `ElevenLabsRealtimeTranscriptionClient$Listener`(25):
  실시간 WS 스트림 오케스트레이션 — 대부분 실제 소켓 콜백이라 opt-in 스모크 테스트가 담당.
  목킹 ROI가 낮아 전량 추적하지 않는다. 순수 결정 분기만 여력이 되면 선별 보강.
- DTO/`Result`/`$Companion` copy() 합성 분기, `GlobalExceptionHandler`(1분기) — 무의미.

## 검증
- Tier별 테스트 추가 후 대상 클래스의 미커버 핵심 분기가 줄었는지 `koverHtmlReport`로 확인.
- `./gradlew test`(스모크 제외) 전량 통과, `./gradlew spotlessCheck` 통과.
- 로컬 `codex exec review --base dev` 게이트 통과.

## 산출물 흐름
1. 이 spec 커밋 (feature/app-166 브랜치)
2. plan 작성 → Tier별 TDD 구현
3. codex 게이트 → PR → dev squash merge → APP-166 Done
