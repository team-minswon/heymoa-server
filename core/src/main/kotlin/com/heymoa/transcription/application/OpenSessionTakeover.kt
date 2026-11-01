package com.heymoa.transcription.application

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.TranscriptionSession
import java.time.Duration
import java.time.Instant

/** 새 시작이 노트의 열린 세션을 만났을 때의 처분. 닫기·예외·로그는 부르는 쪽이 맡는다. */
sealed interface OpenSessionVerdict {
    /** 같은 사람의 만료 전 READY 라 새로 만들지 않고 그대로 돌려준다. */
    data object Reuse : OpenSessionVerdict

    /** 걷어 내고 새로 시작한다. */
    data class Interrupt(val reason: TranscriptionSessionEndReason) : OpenSessionVerdict

    /** 남의 녹음인데 그 기기가 끊겨 있다. 워치독이 곧 닫는다. */
    data object RecorderDisconnected : OpenSessionVerdict

    data object AlreadyRecording : OpenSessionVerdict
}

object OpenSessionTakeover {
    fun judge(
        open: TranscriptionSession,
        userId: String,
        clientInstanceId: String?,
        now: Instant,
        abandonAfter: Duration,
    ): OpenSessionVerdict {
        val stale = open.staleReason(now, abandonAfter)
        return when {
            // 같은 사람의 READY 는 아직 소리가 없으니 그대로 준다. ACTIVE 는 돌려주지 않는다 — 시작은 늘 새 캡처 시계
            // (조각 번호 0, 새 AudioContext)라 이어 붙이면 번호가 확정분 아래로 버려지고 캡처 좌표가 옛 소리와 겹친다.
            // 끊긴 녹음을 잇는 길은 같은 세션으로의 부착(STOMP)이다.
            open.startedByUserId == userId && open.status == TranscriptionSessionStatus.READY && !open.isReadyExpired(
                now,
            ) ->
                OpenSessionVerdict.Reuse

            // 워치독이 닫을 세션(만료된 READY·버려진 ACTIVE)은 다음 판을 기다리지 않고 같은 사유로 걷는다
            stale != null -> OpenSessionVerdict.Interrupt(stale)

            // 자기 세션은 재개 창을 기다리지 않는다. 리스가 살아 있어도 그 세션을 연 탭이 다시 누른 것이면 그 탭은
            // 이미 떠났다 — detach 는 리스를 안 지워서, 기다리면 새로고침 뒤 10~15초 동안 409 다
            open.startedByUserId == userId && (!open.leaseHeld(now) || open.openedBy(clientInstanceId)) ->
                OpenSessionVerdict.Interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)

            // 남의 녹음인데 그 기기가 끊겨 있다. 워치독이 곧 닫는다 — 「녹음 중」과 화면이 할 말이 다르다
            open.status == TranscriptionSessionStatus.ACTIVE && !open.leaseHeld(
                now,
            ) -> OpenSessionVerdict.RecorderDisconnected

            else -> OpenSessionVerdict.AlreadyRecording
        }
    }
}
