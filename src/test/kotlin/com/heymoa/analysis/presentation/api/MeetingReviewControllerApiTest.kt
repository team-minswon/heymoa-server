package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class MeetingReviewControllerApiTest(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val create: CreateMeetingReviewService,
    private val add: AddMeetingReviewItemService,
    private val get: GetMeetingReviewService,
) : AbstractApiTest() {
    @Test
    fun `검토본 생성 재접수는 같은 저장본을 반환합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val path = "/v1/notes/${f.noteId}/meeting-review"
        val responses = List(2) {
            given().cookie(cookieName(), accessToken(f.user)).post(path)
                .then().statusCode(200).extract().jsonPath().getMap<String, Any>("data")
        }
        assertThat(responses[1]).isEqualTo(responses[0])
        assertThat(responses[0]["noteId"]).isEqualTo(f.noteId)
        assertThat(responses[0]["items"]).isEqualTo(emptyList<Any>())
        assertThat(responses[0]["reviewVersion"]).isEqualTo(1)
    }

    @Test
    fun `멤버 조회는 검토본을 만들지 않고 다른 프로젝트 접근을 허용하지 않습니다`() {
        val f = fixtures.memberWithNote()
        val path = "/v1/notes/${f.noteId}/meeting-review"
        for (invalid in listOf("not-a-tsid", "ZZZZZZZZZZZZZ")) {
            given().cookie(cookieName(), accessToken(f.user))
                .get("/v1/notes/$invalid/meeting-review").then().statusCode(400)
        }
        given().cookie(cookieName(), accessToken(f.user)).get(path).then().statusCode(404)
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val member = fixtures.addMember(f.workspace)
        val outsider = fixtures.memberWithNote()
        given().cookie(cookieName(), accessToken(member)).get(path).then().statusCode(200)
            .body("data.reviewId", org.hamcrest.Matchers.equalTo(review.id))
        given().cookie(cookieName(), accessToken(outsider.user)).get(path).then().statusCode(404)
    }

    @Test
    fun `사람 추가는 원본 없음과 원문을 보존하고 오래된 CAS와 비시작자 쓰기를 거절합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        create(f.userId, f.noteId)
        val path = "/v1/notes/${f.noteId}/meeting-review/items"
        val body = """{"expectedReviewVersion":1,"kind":"ACTION_ITEM","content":"직접 추가",
            "assigneeText":"담당 팀","dueText":"다음 회의 전"}"""
        val other = fixtures.addMember(f.workspace)
        given().cookie(cookieName(), accessToken(other)).body(body).post(path).then().statusCode(403)
        given().cookie(cookieName(), accessToken(f.user)).body(body).post(path).then().statusCode(201)
            .body("data.reviewVersion", org.hamcrest.Matchers.equalTo(2))
        val item = get(f.userId, f.noteId).items.single()
        assertThat(item.originalProposalRef).isNull()
        assertThat(item.authoredByUserId).isEqualTo(f.userId)
        assertThat(item.assigneeText).isEqualTo("담당 팀")
        assertThat(item.dueText).isEqualTo("다음 회의 전")
        given().cookie(cookieName(), accessToken(f.user)).body(body).post(path).then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFLICT"))
        assertThat(get(f.userId, f.noteId).items).hasSize(1)
    }

    @Test
    fun `수정은 담당 기한 생략과 해제를 구분하고 잘못된 입력과 판 충돌을 보존합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val review = create(f.userId, f.noteId)
        val added = add(
            f.userId,
            f.noteId,
            review.revision,
            ProposalKind.ACTION_ITEM,
            "기존 내용",
            assigneeText = "담당 팀",
            dueText = "다음 회의 전",
        )
        val itemId = added.items.single().itemId
        val path = "/v1/notes/${f.noteId}/meeting-review/items/$itemId"
        for (change in listOf(
            "\"content\":null",
            "\"included\":null",
            "\"content\":\" \"",
            "\"assigneeText\":\" \"",
            "\"dueText\":\" \"",
        )) {
            val body = """{"expectedReviewVersion":2,"expectedItemRevision":1,$change}"""
            given().cookie(cookieName(), accessToken(f.user)).body(body).patch(path).then().statusCode(400)
            assertThat(get(f.userId, f.noteId)).isEqualTo(added)
        }
        val clear = """{"expectedReviewVersion":2,"expectedItemRevision":1,"assigneeText":null,"included":false}"""
        given().cookie(cookieName(), accessToken(f.user)).body(clear).patch(path).then().statusCode(200)
        val changed = get(f.userId, f.noteId)
        assertThat(changed.revision).isEqualTo(3)
        assertThat(changed.items.single().revision).isEqualTo(2)
        assertThat(changed.items.single().assigneeText).isNull()
        assertThat(changed.items.single().dueText).isEqualTo("다음 회의 전")
        assertThat(changed.items.single().included).isFalse()
        given().cookie(cookieName(), accessToken(f.user)).body(clear).patch(path).then().statusCode(409)
        val restore = """{"expectedReviewVersion":3,"expectedItemRevision":2,"included":true}"""
        given().cookie(cookieName(), accessToken(f.user)).body(restore).patch(path).then().statusCode(200)
        assertThat(get(f.userId, f.noteId).items.single().included).isTrue()
    }
}
