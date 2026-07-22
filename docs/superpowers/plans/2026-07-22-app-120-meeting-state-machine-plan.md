# APP-120 회의 상태 머신 재작업 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** MeetingStatus 3-상태(PAUSED 추가) + 회의 시작자 저장·검증으로 중지/재개/종료·녹음 재시작을 시작자만 조작하게 하고, `Note.isMeetingActive()`로 ACTIVE 판정을 캡슐화한다.

**Architecture:** 상태 전이·시작자 검증은 전부 Note 도메인 메서드에 캡슐화(`startMeetingBy`/`pauseMeeting`/`resumeMeeting`/`endMeeting`/`isMeetingActive`), 서비스는 멤버십 확인(`requireNoteMemberForUpdate`)과 전사 세션 조율만 한다. V11은 nullable 컬럼 추가만이라 backfill 없음.

**Tech Stack:** Kotlin Spring Boot, Flyway(V11), Kotest/JUnit5, REST Docs

## Global Constraints

- spec: `docs/superpowers/specs/2026-07-22-app-120-meeting-state-machine-design.md` — 상태·권한 표가 단일 출처
- 계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml` pauseMeeting·resumeMeeting (403 NOT_MEETING_STARTER / 409 MEETING_NOT_IN_PROGRESS·MEETING_NOT_PAUSED·ACTIVE_TRANSCRIPTION_SESSION / 404 / 401)
- **ACTIVE = `meetingStatus == IN_PROGRESS && meetingStartedById != null`** — `Note.isMeetingActive()`로만 노출
- 시작자 규칙: 최초 녹음 시작 유저가 시작자. 이후 녹음 재시작·중지·재개는 시작자만. 종료는 시작자 있으면 시작자만, null이면 멤버 누구나
- 루트 AGENTS.md + DocsTest 전 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 필독. 커밋 전 spotlessApply

---

### Task 1: 도메인 상태 머신 + V11 + 예외/에러 코드

**Files:**
- Modify: `src/main/kotlin/com/heymoa/note/domain/MeetingStatus.kt` (PAUSED 추가 — IN_PROGRESS와 ENDED 사이)
- Modify: `src/main/kotlin/com/heymoa/note/domain/Note.kt`
- Create: `src/main/resources/db/migration/V11__note_meeting_starter.sql`
- Create: `src/main/kotlin/com/heymoa/note/application/exception/NotMeetingStarterException.kt`, `MeetingNotInProgressException.kt`, `MeetingNotPausedException.kt` (BaseException 상속, 기존 NoteNotFoundException 패턴)
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt` — note 섹션에 `NOT_MEETING_STARTER(FORBIDDEN, "회의 시작자만 조작할 수 있습니다.")`, `MEETING_NOT_IN_PROGRESS(CONFLICT, "진행 중인 회의가 아닙니다.")`, `MEETING_NOT_PAUSED(CONFLICT, "중지된 회의가 아닙니다.")`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt` — 매핑 3건 추가
- Test: `src/test/kotlin/com/heymoa/note/domain/NoteTest.kt` (기존 파일 있으면 확장, 없으면 신규)

**Interfaces (Produces):**
```kotlin
// Note.kt 추가분
@Column(name = "meeting_started_by_user_id", length = 13)
var meetingStartedById: String? = null
    protected set

/** 최초 호출 유저를 시작자로 기록. 이미 있으면 시작자만 통과 (녹음 재시작 게이트). */
fun startMeetingBy(userId: String) {
    if (meetingStatus != MeetingStatus.IN_PROGRESS) throw MeetingNotInProgressException()
    val starter = meetingStartedById
    if (starter == null) {
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        meetingStartedById = userId
    } else if (starter != userId) {
        throw NotMeetingStarterException()
    }
}

fun pauseMeeting(userId: String) {
    requireStarter(userId)
    if (meetingStatus != MeetingStatus.IN_PROGRESS) throw MeetingNotInProgressException()
    meetingStatus = MeetingStatus.PAUSED
}

fun resumeMeeting(userId: String) {
    requireStarter(userId)
    if (meetingStatus != MeetingStatus.PAUSED) throw MeetingNotPausedException()
    meetingStatus = MeetingStatus.IN_PROGRESS
}

/** 시작자 null(녹음 전)이면 멤버 누구나 종료 가능 — 빈 노트 정리 허용. PAUSED에서도 종료 가능. */
fun endMeetingBy(userId: String) {
    meetingStartedById?.let { if (it != userId) throw NotMeetingStarterException() }
    if (meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
    meetingStatus = MeetingStatus.ENDED
}

/** ACTIVE 판정 단일 출처 — 공유 챗봇 게이트(APP-105)·web 표시가 이 결과만 소비한다. */
fun isMeetingActive(): Boolean = meetingStatus == MeetingStatus.IN_PROGRESS && meetingStartedById != null

private fun requireStarter(userId: String) {
    val starter = meetingStartedById ?: throw NotMeetingStarterException()
    if (starter != userId) throw NotMeetingStarterException()
}
```
주의: 기존 `endMeeting()`(인자 없음)은 `endMeetingBy(userId)`로 대체하고 호출부(`EndMeetingService`)를 함께 수정한다. `MeetingAlreadyEndedException`은 analysis 도메인에 이미 존재(`com.heymoa.analysis.application.exception`) — Note 도메인이 analysis 예외를 참조하면 의존 방향이 어긋나므로, **기존 예외를 그대로 던지지 말고 endMeetingBy에서는 상태 검사만 하고 ENDED 예외는 기존처럼 EndMeetingService에 남겨도 된다** — 구현 시 의존 방향(note domain → analysis exception 금지)을 지키는 쪽으로 조정하고 보고에 기록.

V11:
```sql
-- APP-120: 회의 시작자 저장. 기존 노트는 시작자를 알 수 없어 null 유지 (종료는 멤버 누구나 규칙으로 안전).
ALTER TABLE notes
  ADD COLUMN meeting_started_by_user_id VARCHAR(13);
ALTER TABLE notes
  ADD CONSTRAINT fk_notes_meeting_starter FOREIGN KEY (meeting_started_by_user_id) REFERENCES users (id);
```

- [ ] Step 1: NoteTest에 전이 표 전체 테스트 작성 (startMeetingBy 최초 기록/비시작자 거부/PAUSED에서 거부, pause/resume 성공·403·409, endMeetingBy 시작자·null 규칙, isMeetingActive 3분기) → 실패 확인
- [ ] Step 2: 구현 (위 코드 + enum + V11 + 예외 + AppErrorType/Handler)
- [ ] Step 3: 기존 호출부 컴파일 수정 — `EndMeetingService`의 `note.endMeeting()` → `note.endMeetingBy(userId)` (ENDED 선검사 제거 가능 — 도메인이 던지면 매핑 확인), `StartTranscriptionSessionService`는 Task 2에서 재작업하므로 여기선 ENDED 검사 유지 + 컴파일만
- [ ] Step 4: `./gradlew spotlessApply && ./gradlew spotlessCheck build` 통과
- [ ] Step 5: 커밋 `feat: 회의 상태 머신 3-상태 + 시작자 도메인 규칙 (V11)`

---

### Task 2: 서비스 계층 — pause/resume 신설 + start/end 게이트 재작업

**Files:**
- Create: `src/main/kotlin/com/heymoa/note/application/PauseMeetingService.kt`, `ResumeMeetingService.kt` (+ dto 필요 시)
- Modify: `src/main/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionService.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/application/EndMeetingService.kt`
- Test: `PauseMeetingServiceIT`, `ResumeMeetingServiceIT` (신규), `StartTranscriptionSessionServiceIT`·`EndMeetingServiceIT` (기존 확장)

**Interfaces:**
- Consumes: Task 1 도메인 메서드 전부
- Produces: `PauseMeetingService.invoke(userId, noteId): MeetingStatus`, `ResumeMeetingService.invoke(userId, noteId): MeetingStatus`

핵심 로직:
```kotlin
@Service
class PauseMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): MeetingStatus {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        // EndMeetingService와 동일 관례: ACTIVE 전사 세션이 있으면 web이 녹음을 먼저 끊어야 한다.
        transcriptionSessionRepository.findOpenByNoteIdForUpdate(noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.ACTIVE) throw ActiveTranscriptionSessionException()
            open.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        }
        note.pauseMeeting(userId)
        return note.meetingStatus
    }
}
```
주의: `TranscriptionSessionEndReason.MEETING_ENDED`를 pause에 재사용하는 게 어색하면 enum에 `MEETING_PAUSED` 추가 (asyncapi 계약의 endReason enum 영향 확인 — `asyncapi.yml`에 있으면 함께 갱신하고 `npx --yes @asyncapi/cli validate asyncapi.yml`). Resume은 전사 세션 관여 없음 (재개 후 web이 start-transcription 재호출).

`StartTranscriptionSessionService` 게이트 재작업: 기존 `if (ENDED) throw MeetingAlreadyEnded` →
```kotlin
if (note.meetingStatus != MeetingStatus.IN_PROGRESS) {
    if (note.meetingStatus == MeetingStatus.ENDED) throw MeetingAlreadyEndedException()
    throw MeetingNotInProgressException() // PAUSED — resume 먼저
}
note.startMeetingBy(command.userId) // 최초면 시작자 기록, 아니면 시작자 검증 (403)
```

`EndMeetingService`: Task 1에서 endMeetingBy로 교체됨 — 시작자 검증 IT 케이스 추가.

- [ ] Step 1: IT 작성 (pause: 성공·비시작자 403·PAUSED 409·ACTIVE 세션 409 / resume: 성공·403·IN_PROGRESS 409 / start: PAUSED 409·비시작자 403·최초 시작자 기록 / end: 비시작자 403·시작자 null이면 아무 멤버나) → 실패 확인
- [ ] Step 2: 구현 → 통과
- [ ] Step 3: `./gradlew spotlessCheck build` → 커밋 `feat: 회의 중지/재개 서비스 + 녹음·종료 시작자 게이트`

---

### Task 3: presentation + DocsTest + 계약 검증

**Files:**
- Create: `src/main/kotlin/com/heymoa/note/presentation/api/MeetingController.kt` (또는 기존 NoteController 확장 — 기존 구조 따르되 meeting-end가 AnalysisController에 있으므로 신설 컨트롤러 권장)
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteResponse.kt` + 목록 projection/QueryDao — `meetingStartedBy {userId, name}` nullable (users 조인)
- Test: `MeetingControllerDocsTest` 신규, `NoteControllerDocsTest`·`AnalysisControllerDocsTest`(meetingEnd 403 추가)·`TranscriptionSessionControllerDocsTest`(403 추가) 갱신

**Interfaces:**
- Produces: `POST /v1/notes/{noteId}/meeting-pause`·`meeting-resume` → 200 `{meetingStatus}` (v2-draft MeetingStatusResponse), NoteResponse에 meetingStartedBy

- [ ] Step 1: 컨트롤러·DTO 구현 (`MeetingStatusResponse(meetingStatus: MeetingStatus)`)
- [ ] Step 2: NoteResponse·projection에 meetingStartedBy(users 조인 — 기존 NoteQueryDao 패턴) 반영, 기존 note DocsTest 필드 추가
- [ ] Step 3: DocsTest — pauseMeeting_Success/_NotMeetingStarterException/_MeetingNotInProgressException/_ActiveTranscriptionSessionException/_NoteNotFoundException, resumeMeeting 4종. meetingEnd·startTranscription에 _NotMeetingStarterException 추가 (지원 규칙: 같은 status 여러 예외는 각각 identifier)
- [ ] Step 4: `rm -rf build/generated-snippets build/api-spec && ./gradlew spotlessCheck build openapi3` + 생성 스펙 vs v2-draft 대조 (pauseMeeting·resumeMeeting statuses·코드) 보고에 기록
- [ ] Step 5: 커밋 `feat: 회의 중지/재개 API + 시작자 문서화`

## Self-Review

- spec 표의 모든 전이·권한이 Task 1(도메인)·2(서비스)·3(문서화)에 매핑됨
- MEETING_ALREADY_ENDED(기존 409)와 MEETING_NOT_IN_PROGRESS(신규 409) 구분: ENDED엔 기존 코드 유지 (web 호환)
- 의존 방향 주의(note domain → analysis exception 금지)를 Task 1에 명시
- endReason enum 확장 시 asyncapi 검증 명시
