package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession

    fun findById(id: String): TranscriptionSession?

    fun findByIdForUpdate(id: String): TranscriptionSession?

    /** 잠그기 전에 노트 id 만 얻는다. 엔티티를 실으면 잠근 뒤 재조회가 그 스냅샷을 돌려준다. */
    fun findNoteIdById(id: String): String?

    /**
     * [epoch] 가 아직 주인인 ACTIVE 세션에만 리스를 민다. 엔티티를 싣지 않으므로 닫힌 세션을 되살리지 못한다.
     * 갱신된 행이 있으면 true.
     */
    fun renewLease(id: String, epoch: Int, now: java.time.Instant, until: java.time.Instant): Boolean

    fun isActive(id: String): Boolean

    /**
     * 세션의 캡처 원점을 **비어 있을 때만** 적고 적힌 값을 돌려준다. 여럿이 겨루면 먼저 쓴 쪽이 이기고 진 쪽은 이긴 값을 받는다.
     * 세션이 없으면 null.
     */
    fun fixCaptureOrigin(id: String, captureOriginSamples: Long): Long?

    /** [epoch] 가 주인인 ACTIVE 세션에 넘기기를 열고 지난 이음매를 지운다(APP-728). 열었으면 true. */
    fun openHandover(id: String, epoch: Int): Boolean

    /** [fromEpoch] 가 연 넘기기에 옛 스트림이 자른 자리를 적는다. */
    fun closeHandover(id: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean

    /** 아직 안 자른 [fromEpoch] 의 넘기기에 새 스트림이 들은 끝을 적는다. 지금 주인([epoch])만 적는다. */
    fun recordHandoverHeard(id: String, fromEpoch: Int, epoch: Int, heardMs: Long)

    /** [fromEpoch] 의 옛 주인이 넘기는 중 살아 있다고 DB 시각으로 적는다. 세션 행을 잠그지 않는다. */
    fun markHandoverAlive(id: String, fromEpoch: Int)

    /** 아직 안 자른 [fromEpoch] 의 넘기기에서 옛 주인이 살아 있다고 마지막으로 적은 뒤 지난 ms(DB 시각). 없으면 null. */
    fun findHandoverFromStalledMs(id: String, fromEpoch: Int): Long?

    /** 열린 채 안 자른 넘기기가 아니면 그 세션의 살아 있음 행을 지운다. 새 부착은 행이 없으면 옛 서버가 죽었다고 보지 않는다. */
    fun clearHandoverAlive(id: String)

    /** 세션이 끝날 때 그 세션의 살아 있음 행을 지운다. */
    fun deleteHandoverAlive(id: String)

    /** 옛 스트림이 끝내 안 자른 넘기기를 거두고 그 살아 있음 행을 지운다. 다음 부착들이 넘겨받지 않는다. */
    fun abandonHandover(id: String, fromEpoch: Int)

    /** 아직 안 자른 넘기기를 [epoch] 가 넘겨받았다고 적고, 옛 주인이 적은 들은 끝을 지운다. */
    fun acceptHandover(id: String, epoch: Int)

    fun findOpenByNoteId(noteId: String): TranscriptionSession?

    fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession?

    /** 리스가 [deadline] 전에 끝난 ACTIVE 세션. 워치독이 읽는다. */
    fun findActiveAbandoned(deadline: java.time.Instant): List<TranscriptionSessionRef>

    /** 회의 종료로 닫혔지만 스트림이 마지막 오디오 길이를 아직 확정하지 않은 세션. */
    fun hasUnsealedMeetingEndedSession(noteId: String): Boolean

    /** 스트림이 돌아오지 않아 정산 상한을 넘긴 세션. */
    fun findUnsealedMeetingEndedBefore(deadline: java.time.Instant): List<TranscriptionSessionRef>

    /** 회의 축 순서로. 세션 사이가 `PAUSE` 공백이고, 세션 안이 나머지 둘이다. */
    fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession>

    /** 이 노트에서 이미 끝난 세션들의 길이 합. 다음 세션의 회의 축 원점이다. */
    fun sumEndedDurationMs(noteId: String): Long

    /** 구 인스턴스가 롤링 중 활성화한 세션을 포함한 최초 시작 시각. */
    fun findEarliestStartedAt(noteId: String): java.time.Instant?

    fun flush()
}
