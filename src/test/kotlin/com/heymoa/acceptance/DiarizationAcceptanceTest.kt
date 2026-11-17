package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.DiarizationSteps
import com.heymoa.support.acceptance.NoteSteps
import com.heymoa.support.acceptance.TranscriptionSteps
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test

class DiarizationAcceptanceTest(
    private val 노트: NoteSteps,
    private val 전사: TranscriptionSteps,
    private val 화자: DiarizationSteps,
) : AbstractAcceptanceTest() {
    private fun 두_사람이_말한_회의(사용자ID: com.heymoa.user.domain.User, 노트ID: String): String {
        val 세션ID = 전사.전사를_시작한다(사용자ID, 노트ID)
        전사.접속한다(사용자ID, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            연결.발화한다("먼저 결제 쪽부터 보죠", 0, 2_000)
            연결.받는다("final")
            연결.발화한다("저는 QA 일정을 맡겠습니다", 10_000, 12_000)
            연결.받는다("final")
            연결.끝낸다()
            연결.받는다("completed")
        }
        전사.세션이_상태가_되기를_기다린다(사용자ID, 세션ID, "COMPLETED")
        return 세션ID
    }

    @Test
    fun `업체가 준 화자가 회의 축에서 제 발화에 붙는다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("기록자", "diarization@example.com")
        val 세션ID = 두_사람이_말한_회의(사용자, 노트ID)
        화자.소리를_남긴다(세션ID, 초 = 20)
        화자.업체에_제출된_잡을_만든다(노트ID, "p-acceptance")

        화자.업체가_화자_결과를_보낸다(
            "p-acceptance",
            Triple("SPEAKER_00", 0.0, 3.0),
            Triple("SPEAKER_01", 9.5, 13.0),
        ).statusCode(200)

        전사.전사문을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.diarization.status", equalTo("MAPPED"))
            .body("data.segments[0].speakerLabel", equalTo("A"))
            .body("data.segments[1].speakerLabel", equalTo("B"))
            .body("data.diarization.speakers.size()", equalTo(2))
            .body("data.diarization.speakers[0].representativeSegmentId", notNullValue())
            .body("data.diarization.speakers.find { it.label == 'A' }.segmentCount", equalTo(1))
            .body("data.diarization.speakers.find { it.label == 'A' }.confirmed", equalTo(false))
    }

    @Test
    fun `화자에 참석자를 연결하면 전사문에 이름이 실린다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("기록자", "assign@example.com")
        val 세션ID = 두_사람이_말한_회의(사용자, 노트ID)
        화자.소리를_남긴다(세션ID, 초 = 20)
        화자.업체에_제출된_잡을_만든다(노트ID, "p-assign")
        화자.업체가_화자_결과를_보낸다("p-assign", Triple("SPEAKER_00", 0.0, 3.0)).statusCode(200)

        화자.화자에_참석자를_연결한다(사용자, 노트ID, "A", requireNotNull(사용자.id)).statusCode(200)

        전사.전사문을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.diarization.speakers[0].assignedName", equalTo("기록자"))
            .body("data.diarization.speakers[0].confirmed", equalTo(true))
    }
}
