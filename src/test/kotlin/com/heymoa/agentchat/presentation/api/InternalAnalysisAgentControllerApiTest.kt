package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.UpdateMeetingReviewItemCommand
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.LiveTurn
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

class InternalAnalysisAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
) : AbstractApiTest() {
    @Test
    fun `승인 뒤 사람이 검토를 고쳤어도 에이전트의 항목 추가는 그 시점의 판으로 성공하고 새 항목을 가리킨다`() {
        val t = fixtures.liveTurn()
        val humanItem = endedMeetingItem(t)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_CREATE)
        humanEditContent(t, humanItem, "사람이 고친 내용")

        val newItem = create(t, approvalId)
            .statusCode(201)
            .body("data.target.kind", equalTo("REVIEW_ITEM"))
            .extract().path<String>("data.target.id")

        val items = fixtures.meetingReview(t.f.noteId).items
        assertThat(items.map { it.itemId }).containsExactlyInAnyOrder(humanItem, newItem)
        assertThat(items.single { it.itemId == newItem }.content).isEqualTo("에이전트 항목")
        assertThat(items.single { it.itemId == humanItem }.content).isEqualTo("사람이 고친 내용")
    }

    @Test
    fun `확정된 검토에는 에이전트가 항목을 더하지 못하고 공개 경로와 같은 코드로 거절한다`() {
        val t = fixtures.liveTurn()
        endMeeting(t)
        fixtures.approvedNodes(t.f, ProposalKind.ACTION_ITEM to "확정된 항목")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_CREATE)

        create(t, approvalId)
            .statusCode(409)
            .body("error.code", equalTo("MEETING_REVIEW_CONFIRMED"))
    }

    @Test
    fun `승인 뒤 사람이 내용을 고쳐도 에이전트는 기한만 바꾸고 사람의 내용은 남는다`() {
        val t = fixtures.liveTurn()
        val itemId = endedMeetingItem(t)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_UPDATE)
        humanEditContent(t, itemId, "사람이 고친 내용")

        patch(t, itemId, approvalId, """{"due":{"value":"2026-10-09","before":null}}""")
            .statusCode(200)
            .body("data.data.items[0].content", equalTo("사람이 고친 내용"))
            .body("data.data.items[0].due", equalTo("2026-10-09"))
            .body("data.target.kind", equalTo("REVIEW_ITEM"))
            .body("data.target.id", equalTo(itemId))
            .body("data.overwritten", empty<String>())

        val item = fixtures.meetingReview(t.f.noteId).items.single()
        assertThat(item.content).isEqualTo("사람이 고친 내용")
        assertThat(item.due).isEqualTo(LocalDate.parse("2026-10-09"))
    }

    @Test
    fun `승인 뒤 사람이 같은 필드를 고쳤으면 에이전트 값으로 덮고 그 필드를 알린다`() {
        val t = fixtures.liveTurn()
        val itemId = endedMeetingItem(t)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_UPDATE)
        humanEditContent(t, itemId, "사람이 고친 내용")

        patch(t, itemId, approvalId, """{"content":{"value":"에이전트 내용","before":"처음 내용"}}""")
            .statusCode(200)
            .body("data.data.items[0].content", equalTo("에이전트 내용"))
            .body("data.overwritten", contains("content"))

        assertThat(fixtures.meetingReview(t.f.noteId).items.single().content).isEqualTo("에이전트 내용")
    }

    @Test
    fun `확정된 검토의 항목은 공개 경로와 같은 코드로 거절한다`() {
        val t = fixtures.liveTurn()
        endMeeting(t)
        fixtures.approvedNodes(t.f, ProposalKind.ACTION_ITEM to "확정된 항목")
        val itemId = fixtures.meetingReview(t.f.noteId).items.single().itemId
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_UPDATE)

        patch(t, itemId, approvalId, """{"content":{"value":"바꾼 내용","before":"확정된 항목"}}""")
            .statusCode(409)
            .body("error.code", equalTo("MEETING_REVIEW_CONFIRMED"))
    }

    @Test
    fun `끝나지 않은 회의의 검토는 공개 경로와 같은 코드로 거절한다`() {
        val t = fixtures.liveTurn()
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEM_UPDATE)

        patch(t, "0HZX2K7M9Q4AN", approvalId, """{"included":{"value":false,"before":true}}""")
            .statusCode(409)
            .body("error.code", equalTo("MEETING_NOT_ENDED"))
    }

    @Test
    fun `검토 항목 일괄 수정은 한 잠금에서 모든 항목에 바꾼 필드만 얹고 항목마다 덮은 필드를 알린다`() {
        val t = fixtures.liveTurn()
        val first = endedMeetingItem(t)
        val second = addItem(t, "둘째 내용")
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEMS_BATCH_UPDATE)
        humanEditContent(t, second, "사람이 고친 둘째")

        batchPatch(t, approvalId, batchContentBody(first to "처음 내용", second to "둘째 내용"))
            .statusCode(200)
            .body("data.target.kind", equalTo("MEETING_REVIEW"))
            .body("data.items.target.id", contains(first, second))
            .body("data.items[0].overwritten", empty<String>())
            .body("data.items[1].overwritten", contains("content"))

        val items = fixtures.meetingReview(t.f.noteId).items.associate { it.itemId to it.content }
        assertThat(items).containsEntry(first, "에이전트 내용").containsEntry(second, "에이전트 내용")
    }

    @Test
    fun `검토 항목 일괄 수정은 한 항목이 거절되면 아무 항목도 바꾸지 않는다`() {
        val t = fixtures.liveTurn()
        val itemId = endedMeetingItem(t)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEMS_BATCH_UPDATE)

        batchPatch(t, approvalId, batchContentBody(itemId to "처음 내용", "0HZX2K7M9Q4AN" to "없는 항목"))
            .statusCode(404)
            .body("error.code", equalTo("MEETING_REVIEW_NOT_FOUND"))

        assertThat(fixtures.meetingReview(t.f.noteId).items.single().content).isEqualTo("처음 내용")
    }

    @Test
    fun `검토 항목 일괄 수정에 같은 항목이 두 번 오면 잘못된 요청이고 아무것도 바꾸지 않는다`() {
        val t = fixtures.liveTurn()
        val itemId = endedMeetingItem(t)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.REVIEW_ITEMS_BATCH_UPDATE)

        batchPatch(t, approvalId, batchContentBody(itemId to "처음 내용", itemId to "처음 내용"))
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))

        assertThat(fixtures.meetingReview(t.f.noteId).items.single().content).isEqualTo("처음 내용")
    }

    private fun endMeeting(t: LiveTurn) {
        t.f.note.startMeetingBy(t.userId)
        t.f.note.endMeeting(Instant.now())
        notes.save(t.f.note)
    }

    /** 끝난 회의의 검토본에 사람이 「처음 내용」 할 일 항목 하나를 더합니다. */
    private fun endedMeetingItem(t: LiveTurn): String {
        endMeeting(t)
        return addItem(t, "처음 내용")
    }

    /** 끝난 회의의 검토본에 사람이 할 일 항목 하나를 더하고 그 항목 ID 를 돌려줍니다. */
    private fun addItem(t: LiveTurn, content: String): String {
        val before = fixtures.meetingReview(t.f.noteId)
        val snapshot = add(t.userId, t.f.noteId, before.revision, ProposalKind.ACTION_ITEM, content)
        return snapshot.items.map { it.itemId }.single { id -> before.items.none { it.itemId == id } }
    }

    /** 항목마다 내용을 카드에 보인 값에서 「에이전트 내용」으로 바꿉니다. */
    private fun batchContentBody(vararg items: Pair<String, String>): String =
        items.joinToString(prefix = """{"items":[""", postfix = "]}") { (itemId, before) ->
            """{"itemId":"$itemId","changes":{"content":{"value":"에이전트 내용","before":"$before"}}}"""
        }

    private fun batchPatch(t: LiveTurn, approvalId: String, body: String): ValidatableResponse =
        given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .body(body)
            .patch("/internal/v1/notes/{noteId}/meeting-review/items/batch", t.f.noteId)
            .then()

    private fun humanEditContent(t: LiveTurn, itemId: String, content: String) {
        val review = fixtures.meetingReview(t.f.noteId)
        val item = review.items.single { it.itemId == itemId }
        update(t.userId, t.f.noteId, itemId, UpdateMeetingReviewItemCommand(review.revision, item.revision, content))
    }

    private fun create(t: LiveTurn, approvalId: String): ValidatableResponse =
        given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .body("""{"kind":"ACTION_ITEM","content":"에이전트 항목"}""")
            .post("/internal/v1/notes/{noteId}/meeting-review/items", t.f.noteId)
            .then()

    private fun patch(t: LiveTurn, itemId: String, approvalId: String, body: String): ValidatableResponse =
        given().header("X-Internal-Token", "test-internal-token")
            .contentType(ContentType.JSON)
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .body(body)
            .patch("/internal/v1/notes/{noteId}/meeting-review/items/{itemId}", t.f.noteId, itemId)
            .then()
}
