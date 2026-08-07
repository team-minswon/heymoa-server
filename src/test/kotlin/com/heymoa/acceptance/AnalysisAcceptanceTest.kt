package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.AnalysisSteps
import com.heymoa.support.acceptance.NoteSteps
import com.heymoa.support.acceptance.TranscriptionSteps
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/** 나간 payload에서 세그먼트 id를 집어낸다. 그것을 그대로 근거로 되돌려 보내 왕복을 잇는다. */
private val SEGMENT_ID_IN_PAYLOAD = """"segmentId":"([0-9A-HJKMNP-TV-Z]{13})"""".toRegex()

/**
 * 제품의 중심 흐름 — 노트를 만들고 → 전사하고 → 회의를 끝내고 → heymoa-ai가 분석해 돌려준 결과를
 * 읽기까지.
 *
 * rule `testing`이 "API 진입부터 백그라운드 Worker 접수까지"를 핵심 흐름으로 못박아 뒀는데,
 * **그것을 잇는 테스트가 한 벌도 없었다.** 조각은 전부 있었다 — `EndMeetingServiceIT`가 잡 생성을,
 * `AnalysisDispatchHandlerTest`가 실패 분류를, `HeymoaAiApiIT`가 소켓 호출을,
 * `PersistAnalysisResultServiceIT`가 결과 저장을 본다. 아무도 안 본 것은 **그 조각들이 서로
 * 이어지는가**다: STOMP로 들어온 전사가 heymoa-ai로 나가는 payload에 실리는가, 그 콜백이 다시
 * 조회 API에 나타나는가.
 */
class AnalysisAcceptanceTest(
    private val 노트: NoteSteps,
    private val 전사: TranscriptionSteps,
    private val 분석: AnalysisSteps,
) : AbstractAcceptanceTest() {
    @Test
    fun `전사한 회의를 끝내면 heymoa-ai로 나가고 콜백 결과가 조회된다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("진행자", "host@example.com")
        전사.한_구간을_전사한다(사용자, 노트ID, "다음 주까지 배포한다")
        분석.ai가_접수한다("0K9GVJT2C4Q1Z")

        val 분석ID = 분석.회의를_종료한다(사용자, 노트ID)
        분석.디스패치가_끝나기를_기다린다(사용자, 노트ID)

        // 나간 요청 — 전사가 payload에 실렸는가. 응답만 enqueue하고 넘어가면 본문 유실을 못 본다.
        val 나간요청 = 분석.ai가_받은_요청()
        assertThat(나간요청.path).isEqualTo("/internal/v1/analyses")
        val 나간본문 = 나간요청.body.readUtf8()
        assertThat(나간본문)
            .contains("\"analysisId\":\"$분석ID\"")
            .contains("\"noteId\":\"$노트ID\"")
            .contains("다음 주까지 배포한다")
            .contains("/internal/v1/callbacks/analyses/$분석ID")

        // **근거가 가리킬 대상이 실제로 나가는가.** 이 id가 안 실리면 heymoa-ai는 근거를 댈
        // 방법이 없고, 그 실패는 콜백까지 가서야 드러난다.
        val 세그먼트ID = SEGMENT_ID_IN_PAYLOAD.find(나간본문)?.groupValues?.get(1)
        assertThat(세그먼트ID).describedAs("나간 payload에 segmentId가 실려야 한다").isNotNull()

        분석.최신_분석을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.status", equalTo("RUNNING"))
            .body("data.sections", empty<Any>())

        분석.ai가_결과를_보낸다(분석ID, "배포 일정을 정했다", "배포 준비", "다음 주 배포로 정했다", 세그먼트ID!!)
            .statusCode(204)

        분석.최신_분석을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.analysisId", equalTo(분석ID))
            .body("data.status", equalTo("SUCCEEDED"))
            .body("data.sections.kind", equalTo(listOf("OVERVIEW", "ACTION_ITEM", "DECISION")))
            .body("data.sections[0].items[0].content", equalTo("배포 일정을 정했다"))
            // 근거의 문장은 저장된 사본이 아니라 join 결과다. 전사문이 그대로 돌아오는 것이
            // 이 왕복이 실제로 이어졌다는 증거다.
            .body("data.sections[0].items[0].evidence[0].segmentId", equalTo(세그먼트ID))
            .body("data.sections[0].items[0].evidence[0].text", equalTo("다음 주까지 배포한다"))
            // 근거를 못 찾은 항목도 남는다 (S-022).
            .body("data.sections[1].items[0].content", equalTo("배포 준비"))
            .body("data.sections[1].items[0].evidence", empty<Any>())
    }

    @Test
    fun `heymoa-ai가 400을 답하면 콜백 없이 그 사유가 조회된다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("진행자", "rejected@example.com")
        전사.한_구간을_전사한다(사용자, 노트ID, "짧은 회의")
        분석.ai가_거절한다("INVALID_SEGMENTS", "구간이 너무 짧습니다")

        val 분석ID = 분석.회의를_종료한다(사용자, 노트ID)
        분석.디스패치가_끝나기를_기다린다(사용자, 노트ID)

        // 400은 payload가 같으면 결과도 같으니 워치독 재시도를 기다리지 않고 그 자리에서 마감한다.
        // 콜백이 영영 오지 않는 이 경로에서 사용자가 진짜 사유를 보는지가 요점이다.
        분석.최신_분석을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.analysisId", equalTo(분석ID))
            .body("data.status", equalTo("FAILED"))
            .body("data.errorCode", equalTo("INVALID_SEGMENTS"))
            .body("data.errorMessage", equalTo("구간이 너무 짧습니다"))
    }
}
