package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.transcription.domain.TranscriptionSession

data class LockedNoteSession(val note: Note, val session: TranscriptionSession)

/**
 * 노트와 전사 세션은 한 애그리거트가 아니라 **한 유스케이스 트랜잭션 경계**다(`BoundaryRuleTest` 의 한 단위). 둘을 함께 바꾸는
 * 진입점과 잠금 형태는 이렇다. 어느 것도 잠금 구간 안에서 외부(S3·소켓)를 부르지 않는다.
 *
 * | 진입점 | 잠금 전(트랜잭션 밖) | 잠금 구간 |
 * |---|---|---|
 * | `StartTranscriptionSessionService` (시작) | S3 정합 `reconcileStreamlessSession` | 노트 → 열린 세션 |
 * | `analysis.EndMeetingService` (종료) | S3 정합 `reconcileStreamlessSession` | 노트 → 열린 세션 |
 * | `TranscriptionSessionLifecycleHandler` (부착·봉인·재봉인·완료·중단) | 세션의 노트 id 읽기 | 노트 → 세션 |
 * | `SettleTimedOutMeetingAudioHandler`·`CloseStaleTranscriptionSessionsService` (워치독 정산) | 후보 조회·S3 정합 | 노트 → 세션 |
 *
 * 회의 종료 유스케이스는 로거를 선언한 클래스라 `analysis` 에 둔다. 진입점 선언은 `BoundaryRuleTest` 의
 * `MEETING_LIFECYCLE_ENTRYPOINTS` 가 정본이다.
 *
 * 회의 행 → 세션 행 순서로 잠근다. 세션을 잠그는 경로는 전부 이 순서라야 워치독·복구·발화 저장이 서로 물리지 않는다.
 *
 * 잠그기 전에는 세션의 회의 id 만 읽는다. 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려줘, 그 사이
 * 닫힌 세션을 옛 상태로 덮는다. [noteId] 를 이미 알면 넘긴다. 행이 없으면 null.
 */
fun TranscriptionSessionRepository.lockNoteThenSession(
    notes: NoteRepository,
    sessionId: String,
    noteId: String? = null,
): LockedNoteSession? {
    val note = notes.findByIdForUpdate(noteId ?: findNoteIdById(sessionId) ?: return null) ?: return null
    val session = findByIdForUpdate(sessionId) ?: return null
    return LockedNoteSession(note, session)
}
