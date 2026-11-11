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
 * | `StartTranscriptionSessionService` (시작) | S3 정합 `reconcileStreamlessSession`, 사용량 준비 `RecordingUsagePort.prepare`(집행 공간만, workspace → billing root 짧은 트랜잭션) | 노트 → 열린 세션 (사용량 기간·사용 기록은 잠그지 않는다 — 읽고 기록 행만 넣는다) |
 * | `analysis.EndMeetingService` (종료) | S3 정합 `reconcileStreamlessSession` | 노트 → 열린 세션 |
 * | `analysis.AutoEndPausedMeetingService` (자동 종료, APP-1316) | 후속 행 후보 조회(잠금 없음) | 노트 → 후속 행 → 열린 세션 |
 * | `TranscriptionSessionLifecycleHandler` (부착·봉인·재봉인·완료·중단) | 세션의 노트 id 읽기 | 노트 → 세션 |
 * | `SettleTimedOutMeetingAudioHandler`·`CloseStaleTranscriptionSessionsService` (워치독 정산) | 후보 조회·S3 정합 | 노트 → 세션 |
 * | `RecordingUsageCloseHandler` (노트 삭제 직전 사용량 정산, APP-1562) | 없음(삭제가 프로젝트 → 노트를 쥔 채 부른다) | 프로젝트 → 노트 → (세션·오디오는 읽기만) → 사용량 기간 → 사용 기록 |
 *
 * 회의 종료 유스케이스는 로거를 선언한 클래스라 `analysis` 에 둔다. 사람의 종료와 자동 종료는 행위자와 무관한 종료를
 * `analysis.EndMeetingHandler` 로 함께 부른다(PAUSED 노트라 자동 종료에는 S3 정합이 필요 없다). 진입점 선언은 `BoundaryRuleTest` 의
 * `MEETING_LIFECYCLE_ENTRYPOINTS` 가 정본이다.
 *
 * 녹음 사용량(APP-1562)은 봉인·닫힘·삭제가 노트 → 세션을 쥔 채 billing 의 기간 잔고 → 사용 기록 순으로 잠근다(`RecordingUsagePort`). 시작은 잠그지 않는다.
 * subscription 행은 잠그지 않는다. workspace 잠금이 필요한 root 생성만 시작의 잠금 전 단계(`prepare`)에서 한다 — 노트 잠금 아래에서 workspace 를
 * 잠그면 공간 삭제(workspace → 노트)와 순서가 엇갈린다.
 *
 * 회의 행 → 세션 행 순서로 잠근다. 세션을 잠그는 경로는 전부 이 순서라야 워치독·복구·발화 저장이 서로 물리지 않는다.
 *
 * 노트와 세션은 모두 영속 컨텍스트에 안 붙은 도메인 모델이라 변경 감지로 저장되지 않는다(APP-976·APP-978). 잠금 구간에서 둘을 바꾼 진입점이
 * 각각 `save` 를 명시하고, 노트 → 세션 순서는 저장에도 같다. 같은 트랜잭션의 `save` 는 잠긴 행을 읽어 갱신하므로 잠금은 그대로다.
 * 노트를 바꾼 뒤 동기 이벤트 리스너가 그 값을 읽는 진입점(봉인·종료)은 이벤트를 발행하기 **전에** 노트를 저장한다. 같은 노트를
 * 모델 둘로 들고 둘 다 저장하면 나중 `save` 가 앞의 변경을 되돌리니, 잠근 한 인스턴스만 바꾸고 저장한다.
 *
 * 잠그기 전에는 세션의 회의 id 만 읽는다. 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려줘, 그 사이
 * 닫힌 세션을 옛 상태로 덮는다. [noteId] 를 이미 알면 넘긴다. 행이 없으면 null.
 *
 * ## 삭제와 겹치는 쓰기 (APP-1389·1390·1393~1397)
 *
 * 노트·프로젝트는 물리 삭제이고 딸린 행은 FK CASCADE 로 사라진다. 삭제는 **프로젝트 → 노트** 를 잠근 뒤 지운다(CASCADE 가 세션·잡·요청
 * 행을 지운다). 삭제와 겹칠 수 있는 쓰기(요청·스케줄러·콜백·큐 소비자)는 전부 이 한 규칙을 따른다.
 *
 * 1. **부모 행을 잠근 뒤 존재를 확인하고 쓴다.** 잠그지 않은 `findById`·`exists` 는 커밋 전 삭제를 못 보고, 그 뒤 INSERT 의 FK 검사만
 *    삭제 커밋을 기다렸다가 실패한다(500). 잠그면 삭제 뒤에 줄 서서 「없음」을 받는다. 없으면 업무 예외(404)나 INFO 로 건너뛴다.
 *    잠금 세기: 부모를 바꾸면 `FOR UPDATE`, 자식만 넣으면 `FOR SHARE`·`FOR KEY SHARE` 로 서로를 막지 않는다(노트 생성·후속 행·공백 행).
 * 2. **여럿을 잠그면 프로젝트 → 노트 → 세션·잡·요청 행 순서**다. 부분집합(자식 행 하나만, 노트 하나만)은 괜찮다. 여러 노트를 한
 *    트랜잭션에서 잠가야 하면 id 순이고, 그럴 이유가 없으면 부모마다 트랜잭션을 나눈다(분석 요청 만료 기록).
 * 3. **잠금 밖에서 외부로 내보내는 일은 「의도 기록 → 부작용 → 결과 기록」 셋으로 나눈다.** 의도 기록은 삭제가 지우는 행을 잠근 짧은
 *    트랜잭션이다. 그러면 삭제는 「의도 기록 뒤」(이미 내보낸 것을 지운 것과 같다) 아니면 「의도 기록 전」(내보내지 않는다)으로만
 *    끝난다. 외부 호출 동안 잠금을 쥐지 않는다. 예: 화자 분리 제출의 `SUBMITTING`([com.heymoa.diarization.domain.DiarizationStage]).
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
