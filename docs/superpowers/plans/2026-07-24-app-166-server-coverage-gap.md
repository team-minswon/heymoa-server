# heymoa-server 커버리지 갭 테스트 보강 — 구현 계획

> 실행: 각 Task는 독립 검증 가능한 커밋. TDD(실패 확인 → 구현 → 통과 → 커밋).

**Goal:** kover 상시 도입 후 §2④ 핵심 영역(보안·핵심흐름·동시성·도메인)의 미커버 분기를 선별해 채운다.

**Spec:** `docs/superpowers/specs/2026-07-24-app-166-server-coverage-gap-design.md`

## Global Constraints (AGENTS.md)
- 단위: Kotest `DescribeSpec` + MockK. 통합: JUnit5 + `AbstractIntegrationTest`/`AbstractE2eTest` 확장.
- 통합 테스트 명명: `대상클래스명 + IT`. 값·예외 검증은 AssertJ `assertThat`/`assertThatThrownBy`.
- 테스트 메서드는 **한글 backtick 명명**, `@DisplayName` 금지.
- 사소한 getter/DTO/`$Companion` 테스트 배제(§2④).
- 커밋 전 `./gradlew spotlessCheck` 통과. 커밋 prefix: `test:` / `build:`.

## 검증 유틸
- 대상 커버리지 확인: `./gradlew koverHtmlReport -x elevenLabsSmokeTest` 후 `build/reports/kover/html/index.html`.
- 특정 테스트만: `./gradlew test --tests "com.heymoa.*.XxxTest"`.

---

### Task 1: kover 상시 설정
**Files:** Modify `build.gradle.kts`

- [ ] plugins 블록에 `id("org.jetbrains.kotlinx.kover") version "0.9.9"` 추가.
- [ ] 리포트가 opt-in 스모크 태스크를 끌어와 실패하지 않도록 제외:
```kotlin
kover {
    currentProject {
        instrumentation {
            // elevenlabs-smoke는 실제 API 호출 opt-in 테스트 — 리포트에서 제외
            disabledForTestTasks.add("elevenLabsSmokeTest")
        }
    }
    reports {
        filters {
            excludes {
                classes("com.heymoa.HeymoaApplicationKt", "com.heymoa.HeymoaApplication")
            }
        }
    }
}
```
- [ ] 검증: `./gradlew koverXmlReport koverHtmlReport` (이제 `-x` 없이도) → BUILD SUCCESSFUL, 스모크 태스크 미실행.
- [ ] 커밋: `build: kover 커버리지 리포트 도입 (elevenlabs-smoke 제외)`.

---

### Task 2: Tier1 — HttpCookieOAuth2AuthorizationRequestRepository 단위테스트
**대상:** `common/presentation/api/security/oauth2/HttpCookieOAuth2AuthorizationRequestRepository.kt` (26분기/49라인 미커버)
**Test(신규):** `src/test/kotlin/com/heymoa/common/presentation/api/security/oauth2/HttpCookieOAuth2AuthorizationRequestRepositoryTest.kt`

Kotest `DescribeSpec`, 실제 `ObjectMapper`(jackson-module-kotlin), `MockHttpServletRequest/Response`.
커버할 결정 경로:
- [ ] `saveAuthorizationRequest` → auth 쿠키 + returnTo 쿠키 2개 추가, `secure = request.isSecure` 반영(secure/non-secure 2케이스).
- [ ] `normalizeReturnTo` 분기 전량: 정상 `/path` 통과 · `null`/blank→`/` · 비-`/` 시작→`/` · `//` 시작→`/` · `\` 포함→`/` · null byte(`\u0000`) 포함→`/`.
- [ ] serialize→save→load 라운드트립: 저장한 `OAuth2AuthorizationRequest`가 동등 복원(authorizationUri·clientId·state·scopes·additionalParameters).
- [ ] `loadAuthorizationRequest`: 쿠키 없음→null, 손상 Base64→null(deserialize catch), 정상→복원.
- [ ] `removeAuthorizationRequest`: 존재→쿠키 maxAge=0 삭제 + 원본 반환, 부재→null.
- [ ] `loadReturnTo`: 쿠키 존재(정상/비정상 값→정규화), 부재→`/`.
- [ ] 실패 확인 → 구현 → `./gradlew test --tests "*HttpCookieOAuth2AuthorizationRequestRepositoryTest"` 통과 → 커밋 `test: OAuth2 인가요청 쿠키 저장소 분기·오픈리다이렉트 방지 검증`.

---

### Task 3: Tier1 — OAuth2AuthenticationSuccessHandler 단위테스트
**대상:** `common/presentation/api/security/oauth2/OAuth2AuthenticationSuccessHandler.kt` (8분기/33라인)
**Test(신규):** 같은 패키지 `OAuth2AuthenticationSuccessHandlerTest.kt`

Kotest + mockk. `OAuth2LoginService`·`AuthCookieWriter`·`AuthProperties`·`HttpCookieOAuth2AuthorizationRequestRepository` 목킹, `OAuth2AuthenticationToken`/`OAuth2User` stub, `MockHttpServletRequest/Response`.
커버할 결정 경로:
- [ ] `getClientIp`: `X-Forwarded-For` 존재→첫 IP trim · XFF 없음/blank→`remoteAddr`.
- [ ] email attribute 있음→정상 로그인 커맨드 · email `null`→`IllegalArgumentException("인증에 필요한 이메일이 없습니다.")`.
- [ ] name attribute 없음→`"Anonymous User"` 기본값 · picture 없음→null 허용.
- [ ] returnTo 로드→리다이렉트 URL(`successRedirectUri` + `/auth/callback?returnTo=`) 조립, access/refresh 쿠키 2개 Set-Cookie 헤더.
- [ ] 실패 확인 → 구현 → 통과 → 커밋 `test: OAuth2 로그인 성공 핸들러 IP파싱·필수값·리다이렉트 검증`.

---

### Task 4: Tier2 — 워크스페이스 초대 서비스 IT 보강
**대상 & Test(기존 패턴 `AcceptWorkspaceInvitationServiceIT` 참고, `AbstractIntegrationTest` 확장):**
- [ ] `DeclineWorkspaceInvitationServiceIT`(신규, 6/6 통째): 정상 거절→status DECLINED · 비-PENDING(이미 처리)→예외 · 없는 초대→예외 · 비-대상자 권한→예외.
- [ ] `CancelWorkspaceInvitationServiceIT`(신규/보강, 3/6): 정상 취소(초대자)→CANCELED · 비-PENDING→예외 · 비-초대자 권한→예외.
- [ ] `CreateWorkspaceInvitationServiceIT`(보강, 2/10): 남은 분기 — 중복 PENDING→예외 · 이미 멤버→예외 · 비정규(대소문자) 이메일 처리.
- [ ] `AcceptWorkspaceInvitationServiceIT`(보강, 1/8): 남은 엣지 1분기(대상자 불일치 또는 만료 등 실제 미커버 경로 확인 후).
- [ ] 각 IT는 도메인 팩토리/리포지토리로 초대 seed 후 서비스 호출, AssertJ 검증. 한글 메서드명.
- [ ] 실패 확인 → 구현 → `./gradlew test --tests "*WorkspaceInvitation*IT"` 통과 → 커밋 `test: 워크스페이스 초대 거절·취소·생성 서비스 분기 IT 보강`.

---

### Task 5: Tier2 — 동시성·전사 수명주기
- [ ] `NoteSharedChatLockHandler`(5/16): 기존 IT(`RelayNoteSharedChatMessageServiceIT` 등) 스타일로 락 획득 성공 · 타인 보유 충돌 · 만료 갱신 분기 보강.
- [ ] `TranscriptionSessionLifecycleHandler`(7/24): 세션 상태 전이(활성→완료/중단, 재접속 복구) 미커버 분기 — 기존 `TranscriptionSessionLifecycleHandlerTest`/`IT` 보강.
- [ ] `TranscriptionSession`(도메인, 6/20): 상태 전이 불변식 단위테스트(`TranscriptionSessionTest` 보강) — 잘못된 전이→예외.
- [ ] 실제 미커버 라인은 `koverHtmlReport`에서 클래스별로 확인 후 그 분기만 겨냥.
- [ ] 통과 → 커밋 `test: 노트 공유챗 락·전사 세션 수명주기 분기 보강`.

---

### Task 6: Tier3 — 순수 코덱
- [ ] `ElevenLabsRealtimeMessageCodec`(5/26): 인코딩/디코딩 각 메시지 타입 분기 + 알 수 없는/손상 입력 단위테스트.
- [ ] `OAuthStateCodec`(4/14): state 인코딩→디코딩 라운드트립 · 손상/변조 입력→검증 실패 분기.
- [ ] Kotest `DescribeSpec`, 순수 함수라 목킹 불필요.
- [ ] 통과 → 커밋 `test: ElevenLabs 메시지·OAuth state 코덱 분기 검증`.

---

### Task 7: Tier3 — agentchat 도메인 불변식
- [ ] `NoteSharedChatMessage`(18/47), `AgentChat`(7/20), `AgentChatMessage`(6/23): 기존 도메인 테스트(`NoteSharedChatTest` 등) 스타일로 생성 검증·상태 전이·역할/불변식 미커버 분기 보강.
- [ ] 실제 미커버 분기는 `koverHtmlReport`로 확인 후 겨냥(과한 테스트 금지 — copy()/getter 제외).
- [ ] 통과 → 커밋 `test: agent 챗 도메인 모델 불변식 분기 보강`.

---

### Task 8: 최종 검증 & 병합
- [ ] `./gradlew koverHtmlReport -x elevenLabsSmokeTest` → 대상 클래스 미커버 핵심 분기 감소 확인, branch 총계 개선 기록.
- [ ] `./gradlew test` 전량 통과 + `./gradlew spotlessCheck` 통과.
- [ ] 로컬 `codex exec review --base dev` → 판단 `docs/codex-review-app-166.md` 기록, 클린까지 반복.
- [ ] PR `[APP-166] 서버 커버리지 갭 테스트 보강` → dev squash merge → APP-166 Done.
