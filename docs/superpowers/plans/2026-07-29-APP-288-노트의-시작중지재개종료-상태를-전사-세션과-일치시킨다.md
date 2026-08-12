# APP-288 Meeting Lifecycle Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make note creation, transcription start/stop/resume, and final meeting end share one server-authoritative four-state lifecycle and cumulative active recording time.

**Architecture:** `Note` owns `NOT_STARTED → IN_PROGRESS ↔ PAUSED → ENDED`; existing transcription session commands trigger the non-final transitions. All compound mutations lock note before session. Note list and detail return one timing snapshot calculated from session rows; no pause/resume endpoint or stored duration column is added.

**Tech Stack:** Kotlin 2, Spring Boot 3, JPA/QueryDSL, Flyway, Kotest/JUnit, Spring REST Docs.

## Global Constraints

- Keep `meetingStartedAt` as the first actual ACTIVE timestamp.
- `recordedDurationMs` sums terminal ACTIVE session intervals only.
- `activeSessionStartedAt` is nullable during READY and outside ACTIVE.
- Keep the existing starter-only control rule after the first start.
- Add no pause/resume REST API and no new pause event.
- Lock every lifecycle mutation in note → transcription session order.

---

### Task 1: Four-state note domain and data migration

**Files:**
- Modify: `src/main/kotlin/com/heymoa/note/domain/MeetingStatus.kt`
- Modify: `src/main/kotlin/com/heymoa/note/domain/Note.kt`
- Create: `src/main/resources/db/migration/V17__restore_meeting_lifecycle.sql`
- Test: `src/test/kotlin/com/heymoa/note/domain/NoteTest.kt`
- Test: `src/test/kotlin/com/heymoa/note/domain/MeetingLifecycleBackfillIT.kt`

**Interfaces:**
- Produces: `Note.startMeetingBy(userId)`, `Note.pauseMeeting()`, `Note.endMeetingBy(userId)` and exact enum order `NOT_STARTED, IN_PROGRESS, PAUSED, ENDED`.
- Consumes: existing `meeting_started_by_user_id` and open session partial index.

- [ ] **Step 1: Write failing domain tests**

Cover creation, start/end, start/pause/end, repeated pause/resume, starter preservation, non-starter rejection, and ENDED absorption. Assert `isMeetingActive()` only for `IN_PROGRESS`.

- [ ] **Step 2: Run the focused tests**

Run: `rtk ./gradlew test --tests '*NoteTest'`

Expected: failures for missing enum values and transitions.

- [ ] **Step 3: Implement the minimum state machine**

Set the default to `NOT_STARTED`. Let `startMeetingBy` accept `NOT_STARTED` or `PAUSED`, set the first starter once, and end in `IN_PROGRESS`. Let `pauseMeeting` only change `IN_PROGRESS` to `PAUSED` and no-op for `ENDED` stale callbacks. Let `endMeetingBy` accept started `IN_PROGRESS/PAUSED` notes only.

- [ ] **Step 4: Add and test V17**

Use one set-based update:

```sql
UPDATE notes n
SET meeting_status = CASE
  WHEN EXISTS (
    SELECT 1 FROM transcription_sessions s
    WHERE s.note_id = n.id AND s.status IN ('READY', 'ACTIVE')
  ) THEN 'IN_PROGRESS'
  WHEN n.meeting_started_by_user_id IS NULL THEN 'NOT_STARTED'
  ELSE 'PAUSED'
END
WHERE n.meeting_status <> 'ENDED';

ALTER TABLE notes ALTER COLUMN meeting_status SET DEFAULT 'NOT_STARTED';
```

Test ENDED preservation and all three non-ended branches without editing V16 history.

- [ ] **Step 5: Run and commit**

Run: `rtk ./gradlew test --tests '*NoteTest' --tests '*MeetingLifecycleBackfillIT'`

Commit: `[APP-288] 회의 생명주기 상태 복원`

### Task 2: Atomic transcription-driven transitions

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionService.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionLifecycleHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/RecoverTranscriptionSessionsHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/application/EndMeetingService.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/exception/MeetingNotStartedException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Test: `src/test/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionServiceIT.kt`
- Test: `src/test/kotlin/com/heymoa/transcription/application/TranscriptionSessionLifecycleHandlerIT.kt`
- Test: `src/test/kotlin/com/heymoa/transcription/application/RecoverTranscriptionSessionsHandlerIT.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/application/EndMeetingServiceIT.kt`

**Interfaces:**
- Consumes: Task 1 state methods.
- Produces: session create commits `IN_PROGRESS`; terminal session commits `PAUSED`; final end commits `ENDED`.

- [ ] **Step 1: Write failing integration tests**

Test `NOT_STARTED/PAUSED` start, completed/interrupted/READY-timeout pause, recovery pause, ENDED stale-event protection, NOT_STARTED end rejection, and stop/end concurrency without deadlock.

- [ ] **Step 2: Prove the failures**

Run: `rtk ./gradlew test --tests '*StartTranscriptionSessionServiceIT' --tests '*TranscriptionSessionLifecycleHandlerIT' --tests '*RecoverTranscriptionSessionsHandlerIT' --tests '*EndMeetingServiceIT'`

- [ ] **Step 3: Implement start and terminal transitions**

For terminal handlers, first read the session without a lock to obtain immutable `noteId`, then lock the note, then reload the session `FOR UPDATE`, recheck terminal status, and mutate both. A stale callback for a terminal session or ENDED note must not pause a resumed/ended note.

- [ ] **Step 4: Keep final end behavior explicit**

Reject `NOT_STARTED`; allow `PAUSED`; keep the existing ACTIVE-session 409 so web performs one-confirmation `stop → end`. A READY session may be interrupted with `MEETING_ENDED`.

- [ ] **Step 5: Run focused and concurrency tests**

Expected final states: complete-first yields `COMPLETED + ENDED`; end-first ACTIVE request yields 409, then `COMPLETED + PAUSED`, and retry yields `ENDED`. No duplicate analysis job.

- [ ] **Step 6: Commit**

Commit: `[APP-288] 전사 세션과 회의 상태 원자화`

### Task 3: Shared timing snapshot for list and detail

**Files:**
- Modify: `src/main/kotlin/com/heymoa/note/application/dto/NoteProjection.kt`
- Modify: `src/main/kotlin/com/heymoa/note/application/dto/NoteResult.kt`
- Modify: `src/main/kotlin/com/heymoa/note/application/dto/NoteListProjection.kt`
- Modify: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteQueryDaoImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteListItemResponse.kt`
- Test: `src/test/kotlin/com/heymoa/note/infra/persistence/NoteQueryDaoIT.kt`

**Interfaces:**
- Produces on list and detail: `meetingStartedAt: Instant?`, `recordedDurationMs: Long`, `activeSessionStartedAt: Instant?`.
- Consumes: `transcription_sessions.started_at/ended_at/status`.

- [ ] **Step 1: Write failing query tests**

Assert 10 seconds completed, freeze while paused, 10 seconds base during a second ACTIVE session, then 17 seconds after a 7-second interrupt. Assert READY has null active start and ACTIVE exposes its start.

- [ ] **Step 2: Run the query tests**

Run: `rtk ./gradlew test --tests '*NoteQueryDaoIT'`

- [ ] **Step 3: Extend the existing query projection**

Reuse the existing session metrics query and `Duration.between(startedAt, endedAt).coerceAtLeast(0)`. Do not add a duration column or per-note current-session query.

- [ ] **Step 4: Propagate the snapshot through result and response DTOs**

Creation returns `NOT_STARTED/null/0/null`; detail and list carry all fields as one response snapshot.

- [ ] **Step 5: Run and commit**

Run: `rtk ./gradlew test --tests '*NoteQueryDaoIT' --tests '*NoteControllerDocsTest'`

Commit: `[APP-288] 회의 누적 시간 계약 추가`

### Task 4: REST Docs, OpenAPI, realtime contract, and inactive chat

**Files:**
- Modify: focused Docs tests for notes, sessions, analysis, shared chat, internal context, and exposed enums.
- Verify unchanged: `asyncapi.yml` and note-topic tests; reuse existing recording events.
- Generated: `build/api-spec/openapi3.yml`

**Interfaces:**
- Produces: four-state enums and timing fields in generated OpenAPI.
- Consumes: Tasks 1–3.

- [ ] **Step 1: Make contract tests fail for the new enum and timing fields**

Descriptions must state READY-null semantics and session-interval duration. Assert no meeting pause/resume operations exist.

- [ ] **Step 2: Update chat gates**

Only `IN_PROGRESS` is active; `NOT_STARTED`, `PAUSED`, and `ENDED` return the existing inactive error.

- [ ] **Step 3: Keep realtime additive and minimal**

Use existing `recording.started/stopped` and `meeting.ended` as invalidation signals. Do not add state snapshots or a new pause event.

- [ ] **Step 4: Generate and validate**

Run:

```bash
rtk ./gradlew test --tests '*DocsTest' --tests '*ExposedEnumContractTest'
rtk ./gradlew clean openapi3
rtk npx --yes @asyncapi/cli validate asyncapi.yml
```

- [ ] **Step 5: Commit**

Commit: `[APP-288] 회의 상태와 시간 계약 문서화`

### Task 5: Server verification

**Files:**
- Modify only for failures attributable to APP-288.

- [ ] **Step 1: Run the full gate**

Run: `rtk ./gradlew spotlessCheck build`

- [ ] **Step 2: Inspect migration and generated contract diffs**

Confirm V17 is data-preserving, exact enum values are exposed, detail/list timing fields match, and no pause/resume operation appeared.

- [ ] **Step 3: Leave the branch unchanged when the gate is clean**

If APP-288 caused a failure, fix only its root cause, rerun the full gate, and commit that focused fix.
