package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import java.time.Duration
import java.time.Instant

/**
 * 녹음 세션의 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `TranscriptionSessionEntity` 가 한다(APP-976).
 *
 * [id] 와 감사 시각([createdAt]·[updatedAt])은 **저장 전에는 null** 이고, 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 * 저장에 넘긴 인스턴스는 저장 뒤에도 id 가 없다 — 저장 뒤에 id 가 필요하면 `save` 의 반환값을 쓴다.
 *
 * 이 모델은 영속 컨텍스트에 붙어 있지 않아 **변경 감지로 저장되지 않는다.** 상태를 바꾼 서비스가 `save` 를 명시한다.
 * [captureOriginSamples] 와 `handover*` 는 읽기만 한다 — 쓰는 것은 영속 모듈의 조건부 UPDATE 뿐이고, 모델이 `save` 로
 * 덮지 않는다(엔티티 매핑이 `insertable = false, updatable = false`).
 */
class TranscriptionSession private constructor(
    val id: String?,
    val noteId: String,
    /**
     * 이 세션의 오디오를 보내는 기기의 주인. 남의 마이크는 못 끄기 때문에 있는 값이고,
     * 회의록을 누가 관리하는지와는 아무 상관이 없다.
     *
     * nullable 인 것은 V11 이전 노트 때문이다 — 그 노트들은 시작자 자체가 null 이라 백필해도 빈다.
     * 새로 만들어지는 세션은 항상 채워진다.
     */
    val startedByUserId: String?,
    val readyExpiresAt: Instant,
    status: TranscriptionSessionStatus,
    startedAt: Instant?,
    endedAt: Instant?,
    endReason: TranscriptionSessionEndReason?,
    noteOffsetMs: Long?,
    anchorAt: Instant?,
    sampleRate: Int?,
    channelCount: Int?,
    audioSamples: Long?,
    captureSpanSamples: Long?,
    finalChunkSeq: Int?,
    ownerEpoch: Int,
    leaseUntil: Instant?,
    lastChunkAt: Instant?,
    ownerClientId: String?,
    /**
     * 이 세션의 캡처 원점(`currentFrame` 은 0 에서 시작하지 않는다). 전사·화자 분리·공백이 모두 이것에서 센다.
     * 처음 정해질 때 조건부 UPDATE 로 한 번만 적힌다 — 모델이 쓰면 잠그지 않고 실은 스냅샷이 null 로 덮는다.
     * null 이면 원점을 적기 전 세션이고, 읽는 쪽이 남은 첫 오브젝트로 유도한다.
     */
    val captureOriginSamples: Long?,
    /** 넘기기를 연 옛 에포크. 쓰는 것은 조건부 UPDATE 뿐이다. */
    val handoverFromEpoch: Int?,
    /** 옛 스트림이 자른 자리(회의 축). */
    val handoverCutMs: Long?,
    /** 옛 스트림이 자르기까지 낸 끝 글자. */
    val handoverTail: String?,
    /** 옛 스트림이 발화 끝에서 잘랐다. 아니면 그 발화의 나머지는 새 스트림 몫이다. */
    val handoverCutAtEnd: Boolean?,
    /** 넘기기를 넘겨받은 에포크. 겹치기를 아는 서버만 적는다 — 이것이 주인과 다르면 옛 스트림은 겹치지 않고 끝낸다. */
    val handoverToEpoch: Int?,
    /** 넘겨받는 새 스트림이 들은 끝(회의 축). 옛 스트림은 이것이 발화 끝을 따라왔을 때만 자른다. */
    val handoverHeardMs: Long?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var status: TranscriptionSessionStatus = status
        private set

    var startedAt: Instant? = startedAt
        private set

    var endedAt: Instant? = endedAt
        private set

    var endReason: TranscriptionSessionEndReason? = endReason
        private set

    /** 회의 축에서 이 세션이 시작한 자리. 앞선 세션들의 길이 합이다. */
    var noteOffsetMs: Long? = noteOffsetMs
        private set

    /** 회의 축 원점의 실제 시각. */
    var anchorAt: Instant? = anchorAt
        private set

    /** 실제로 열린 값. 임의 레이트를 못 여는 기기가 있어 계약값과 다를 수 있다. */
    var sampleRate: Int? = sampleRate
        private set

    var channelCount: Int? = channelCount
        private set

    /** 소리가 있는 샘플 수. 받은 바이트 ÷ 2. */
    var audioSamples: Long? = audioSamples
        private set

    /**
     * 회의 축 길이. `audioSamples` + 그 안의 공백.
     *
     * 다음 세션의 `noteOffsetMs` 는 이 값의 합에서 나온다. `audioSamples` 로 더하면
     * 잃은 만큼 뒤가 당겨진다.
     */
    var captureSpanSamples: Long? = captureSpanSamples
        private set

    /** 정상 종료 때 클라이언트가 준 값. 조각을 하나도 못 보냈으면 -1. */
    var finalChunkSeq: Int? = finalChunkSeq
        private set

    /** 붙을 때마다 오른다. 옛 부착의 늦은 쓰기를 가르는 펜싱 번호다. 한 번도 안 붙었으면 0. */
    var ownerEpoch: Int = ownerEpoch
        private set

    /** 지금 부착이 살아 있다고 주장하는 시각. 워치독이 이것으로 버려진 세션을 가른다. */
    var leaseUntil: Instant? = leaseUntil
        private set

    /**
     * 리스를 모르는 옛 서버가 조각마다 미는 시각이고, 그 서버의 워치독은 이것만 본다. 신·구 서버가 함께 도는 롤링 배포에서
     * 서로의 정상 녹음을 안 닫게 리스와 같이 민다.
     */
    var lastChunkAt: Instant? = lastChunkAt
        private set

    /** 지금 부착한 브라우저 탭의 표시. 표시를 안 보내는 클라이언트면 null. */
    var ownerClientId: String? = ownerClientId
        private set

    /** READY인 채로 [readyExpiresAt]에 도달했는지. 만료 시각 정각은 이미 만료다. */
    fun isReadyExpired(now: Instant): Boolean =
        status == TranscriptionSessionStatus.READY && !readyExpiresAt.isAfter(now)

    /**
     * 부착 없이 [window] 가 지난 `ACTIVE` 세션인지. `findStale` 의 SQL 과 같은 판정이다 —
     * 목록으로 뜬 뒤 잠그기 전에 브라우저가 다시 붙을 수 있으므로, 잠근 뒤 이것으로 다시 본다.
     */
    fun isAbandoned(now: Instant, window: Duration): Boolean = status == TranscriptionSessionStatus.ACTIVE &&
        lastAliveAt()?.isBefore(now.minus(window)) == true

    /**
     * 아무도 닫지 않으면 열린 채 남을 세션의 닫을 사유. 만료된 READY 는 `READY_TIMEOUT`, 버려진 ACTIVE 는 `HEARTBEAT_TIMEOUT`,
     * 아니면 null 이다. 워치독(`findStale` 의 SQL 과 같은 판정)과 새 시작의 걷어 내기가 이 하나로 가른다.
     */
    fun staleReason(now: Instant, window: Duration): TranscriptionSessionEndReason? = when {
        isReadyExpired(now) -> TranscriptionSessionEndReason.READY_TIMEOUT
        isAbandoned(now, window) -> TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT
        else -> null
    }

    /** 리스·옛 서버의 조각 시각·시작 시각 중 가장 늦은 것. SQL 의 `greatest(...)` 와 같다 — 널은 건너뛴다. */
    private fun lastAliveAt(): Instant? = listOfNotNull(leaseUntil, lastChunkAt, startedAt).maxOrNull()

    /** 리스를 쥔 다른 탭이 있나. 표시가 한쪽이라도 없으면 같은 탭으로 본다. */
    fun heldByAnotherDevice(clientInstanceId: String?, now: Instant): Boolean = clientInstanceId != null &&
        ownerClientId != null &&
        ownerClientId != clientInstanceId &&
        leaseHeld(now)

    /** 이 탭이 지금 부착의 주인인가. 표시가 한쪽이라도 없으면 모른다(false). */
    fun openedBy(clientInstanceId: String?): Boolean = clientInstanceId != null && ownerClientId == clientInstanceId

    /**
     * 어느 부착이 15초 안에 리스를 밀었나. 롤링 배포의 옛 서버는 리스를 모르고 [lastChunkAt] 만 밀므로 그것도 같은 창으로 본다 —
     * 새 서버는 둘을 같이 밀어 판정이 같다. 녹음 중 판정·새 시작·다른 기기 판정이 모두 이것을 탄다.
     */
    // ponytail: 옛 서버는 lastChunkAt 을 15초에 한 번 밀어 매 주기 끝 한 조각(~100ms)만큼 식어 보인다. 롤링 창에서만이다
    fun leaseHeld(now: Instant): Boolean = leaseUntil?.isAfter(now) == true ||
        lastChunkAt?.plus(LEASE_TTL)?.isAfter(now) == true

    /** 마지막으로 리스를 민 뒤 지난 시간. 한 번도 안 붙었으면 null. */
    fun leaseAgeMs(now: Instant): Long? = leaseUntil?.let { Duration.between(it.minus(LEASE_TTL), now).toMillis() }

    /**
     * 회의 종료가 기다려야 하는 녹음인가.
     *
     * READY 는 리스가 없다(`leaseUntil` null) — 빼면 시작과 부착 사이에 종료가 끼어든다. ACTIVE 는 리스를 쥔 동안만
     * 녹음 중이다. 끊긴 ACTIVE 는 워치독까지 남으므로, 열린 세션이면 녹음 중으로 치면 끊긴 녹음 하나가 종료를 막는다.
     */
    fun isRecording(now: Instant): Boolean = when (status) {
        TranscriptionSessionStatus.READY -> !isReadyExpired(now)
        TranscriptionSessionStatus.ACTIVE -> leaseHeld(now)
        else -> false
    }

    /** 지금 주인이 넘기기를 넘겨받았다고 적었다. */
    fun acceptedHandover(): Boolean = handoverToEpoch == ownerEpoch

    /** 새 부착이 이긴다. 옛 주인이 살았든 죽었든 즉시다. */
    fun attach(clientInstanceId: String?, now: Instant) {
        require(status == TranscriptionSessionStatus.ACTIVE) { "ACTIVE 세션에만 붙을 수 있습니다." }
        ownerEpoch++
        ownerClientId = clientInstanceId
        leaseUntil = now.plus(LEASE_TTL)
        lastChunkAt = now
    }

    /**
     * [noteOffsetMs] 는 이 노트에서 앞선 세션들의 길이 합이다. 중지한 시간은 안 들어간다 —
     * 회의 축에서 제외이기 때문이다. 여기서 확정해 두면 이 세션이 저장하는 모든 발화가
     * 같은 원점을 쓴다.
     */
    fun activate(now: Instant, noteOffsetMs: Long, sampleRate: Int, channelCount: Int) {
        require(status == TranscriptionSessionStatus.READY) { "READY 세션만 시작할 수 있습니다." }
        require(!isReadyExpired(now)) { "만료된 세션은 시작할 수 없습니다." }
        require(noteOffsetMs >= 0) { "회의 축 원점은 음수일 수 없습니다." }
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        require(channelCount > 0) { "채널 수는 양수여야 합니다." }
        status = TranscriptionSessionStatus.ACTIVE
        startedAt = now
        this.noteOffsetMs = noteOffsetMs
        this.anchorAt = now
        this.sampleRate = sampleRate
        this.channelCount = channelCount
    }

    /**
     * 이 세션에 확정 발화를 아직 써도 되는가. `ACTIVE` 뿐이다.
     *
     * 회의 종료로 닫힌 세션은 안 받는다. 회의가 끝나면 ai 가 곧바로 그 경계를 보고, 그 뒤에 행이 붙으면
     * lane 이 `BLOCKED_CONTRACT` 가 되어 DB UPDATE 로만 풀린다. 녹음 중이면 종료가 거절되고 stop 이 도는 동안에도
     * 리스를 밀므로, 종료 뒤에 오는 발화는 끊긴 녹음의 것뿐이다.
     */
    fun acceptsLateUtterance(): Boolean = status == TranscriptionSessionStatus.ACTIVE

    /**
     * 주인 쪽이 닫은 뒤 [grace] 안에 받은 발화인가. 옛 부착은 다른 서버에서 업체 마무리(3초) 중일 수 있다. [receivedAt] 은
     * 업체에게서 받은 시각이다 — DB 가 늦게 돌아와 저장이 늦어도 그 발화는 유예 안에 받은 것이다.
     *
     * 둘이다. 정상 stop(`COMPLETED`) — 재부착한 새 부착이 곧바로 stop 하면 자기 갈래만 기다린다. 같은 사람의 새 시작 —
     * 새 시작과 워치독(과 남의 시작)은 둘 다 `HEARTBEAT_TIMEOUT` 을 남기는데, 워치독 쪽은 [abandonAfter] 가 지나야 닫으므로
     * 닫을 때 버려진 상태가 아니었으면 새 시작이 닫은 것이다. 회의 종료로 닫힌 것은 안 된다 — 회의가 끝났는지는 부르는 쪽이 본다.
     */
    fun inLateUtteranceGrace(receivedAt: Instant, abandonAfter: Duration, grace: Duration): Boolean {
        val ended = endedAt ?: return false
        val closedByOwner = when (status) {
            TranscriptionSessionStatus.COMPLETED -> true

            TranscriptionSessionStatus.INTERRUPTED ->
                endReason == TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT &&
                    lastAliveAt()?.isBefore(ended.minus(abandonAfter)) == false

            else -> false
        }
        return closedByOwner && !ended.plus(grace).isBefore(receivedAt)
    }

    /**
     * 세션이 끝날 때 길이 둘을 함께 굳힌다.
     *
     * 둘이 갈리는 자리다 — [audioSamples] 는 소리가 있는 샘플, [captureSpanSamples] 는
     * 그 사이의 공백까지 포함한 회의 축 길이다. 차이가 이 세션이 잃은 소리다.
     *
     * 다음 세션의 원점은 [captureSpanSamples] 에서 나온다. [audioSamples] 로 더하면 잃은 만큼
     * 뒤가 당겨진다.
     */
    fun recordAudio(audioSamples: Long, captureSpanSamples: Long) {
        require(audioSamples >= 0) { "오디오 샘플 수는 음수일 수 없습니다." }
        require(captureSpanSamples >= audioSamples) { "캡처 길이는 오디오 샘플 수보다 작을 수 없습니다." }
        this.audioSamples = audioSamples
        this.captureSpanSamples = captureSpanSamples
    }

    /**
     * 회의 축에서 이 세션이 끝난 자리. `noteOffsetMs` + 이 세션의 길이다.
     *
     * 순수 산술이다 — `noteOffsetMs` 가 곧 앞선 종료 세션들의 합이므로 조회가 필요 없다.
     * 그래서 실시간 이벤트가 이 값을 공짜로 실을 수 있다.
     *
     * 아직 안 끝났으면 [now] 까지로 친다 — 진행 중인 화면의 시계가 그 위에 선다.
     */
    fun recordedDurationMsAt(now: Instant): Long = axisSpan()?.endMs(now) ?: (noteOffsetMs ?: 0)

    /** 회의 축 위의 이 세션. 시작하지 않았으면 null. */
    fun axisSpan(captureSpanSamples: Long? = this.captureSpanSamples): MeetingAxis.SessionSpan? = startedAt?.let {
        MeetingAxis.SessionSpan(noteOffsetMs ?: 0, it, endedAt, captureSpanSamples, sampleRate, endReason, leaseUntil)
    }

    /** 브라우저가 보냈다고 말한 마지막 조각 번호. 봉인을 `COMPLETE`/`TRUNCATED` 로 가른다. */
    fun recordFinalChunkSeq(finalChunkSeq: Int) {
        this.finalChunkSeq = finalChunkSeq
    }

    fun complete(now: Instant) {
        require(status == TranscriptionSessionStatus.ACTIVE) { "ACTIVE 세션만 완료할 수 있습니다." }
        status = TranscriptionSessionStatus.COMPLETED
        // 호스트 시계가 뒤로 움직여도 종료 자체는 성공시키고 음수 길이는 저장하지 않는다.
        endedAt = maxOf(now, requireNotNull(startedAt))
        endReason = null
    }

    fun interrupt(reason: TranscriptionSessionEndReason, now: Instant) {
        require(status == TranscriptionSessionStatus.READY || status == TranscriptionSessionStatus.ACTIVE) {
            "진행 가능한 세션만 중단할 수 있습니다."
        }
        status = TranscriptionSessionStatus.INTERRUPTED
        endedAt = startedAt?.let { maxOf(now, it) } ?: now
        endReason = reason
    }

    companion object {
        /** 부착이 5초마다 미는 리스의 길이. 세 번 놓치면 식는다. */
        val LEASE_TTL: Duration = Duration.ofSeconds(15)

        fun create(noteId: String, startedByUserId: String?, readyExpiresAt: Instant): TranscriptionSession =
            TranscriptionSession(
                id = null,
                noteId = noteId,
                startedByUserId = startedByUserId,
                readyExpiresAt = readyExpiresAt,
                status = TranscriptionSessionStatus.READY,
                startedAt = null,
                endedAt = null,
                endReason = null,
                noteOffsetMs = null,
                anchorAt = null,
                sampleRate = null,
                channelCount = null,
                audioSamples = null,
                captureSpanSamples = null,
                finalChunkSeq = null,
                ownerEpoch = 0,
                leaseUntil = null,
                lastChunkAt = null,
                ownerClientId = null,
                captureOriginSamples = null,
                handoverFromEpoch = null,
                handoverCutMs = null,
                handoverTail = null,
                handoverCutAtEnd = null,
                handoverToEpoch = null,
                handoverHeardMs = null,
                createdAt = null,
                updatedAt = null,
            )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 세션은 [create] 로 만든다. */
        fun restore(
            id: String,
            noteId: String,
            startedByUserId: String?,
            readyExpiresAt: Instant,
            status: TranscriptionSessionStatus,
            startedAt: Instant?,
            endedAt: Instant?,
            endReason: TranscriptionSessionEndReason?,
            noteOffsetMs: Long?,
            anchorAt: Instant?,
            sampleRate: Int?,
            channelCount: Int?,
            audioSamples: Long?,
            captureSpanSamples: Long?,
            finalChunkSeq: Int?,
            ownerEpoch: Int,
            leaseUntil: Instant?,
            lastChunkAt: Instant?,
            ownerClientId: String?,
            captureOriginSamples: Long?,
            handoverFromEpoch: Int?,
            handoverCutMs: Long?,
            handoverTail: String?,
            handoverCutAtEnd: Boolean?,
            handoverToEpoch: Int?,
            handoverHeardMs: Long?,
            createdAt: Instant,
            updatedAt: Instant,
        ): TranscriptionSession = TranscriptionSession(
            id, noteId, startedByUserId, readyExpiresAt, status, startedAt, endedAt, endReason, noteOffsetMs, anchorAt,
            sampleRate, channelCount, audioSamples, captureSpanSamples, finalChunkSeq, ownerEpoch, leaseUntil,
            lastChunkAt, ownerClientId, captureOriginSamples, handoverFromEpoch, handoverCutMs, handoverTail,
            handoverCutAtEnd, handoverToEpoch, handoverHeardMs, createdAt, updatedAt,
        )
    }
}
