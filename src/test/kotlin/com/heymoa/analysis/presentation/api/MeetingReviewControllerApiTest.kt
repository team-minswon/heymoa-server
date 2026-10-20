package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate

class MeetingReviewControllerApiTest(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val add: AddMeetingReviewItemService,
    private val get: GetMeetingReviewService,
    private val segments: TranscriptSegmentRepository,
    private val proposals: ProposalViewerQueryDao,
    private val apply: ApplyTranscriptAnalysisRunService,
) : AbstractApiTest() {
    @Test
    fun `분석 제안의 선택을 저장하면 다른 멤버의 조회에도 대상 내용과 선택이 실리고 null 은 선택을 지웁니다`() {
        val f = fixtures.memberWithNote()
        val old = fixtures.approvedNodes(
            f,
            ProposalKind.DECISION to "옛 결정",
            note = fixtures.note(f.project, "이전 회의"),
        ).single()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        val segment = TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "결정을 바꿉니다", 0, 1_000)
        val segmentId = requireNotNull(segments.save(segment).id)
        val citation = Citation(segmentId, CitationRole.SUPPORTS, "{}")
        val delta =
            ProposalDelta(
                CreateOperation,
                null,
                ProposalKind.DECISION,
                "새 결정",
                emptyList(),
                listOf(citation),
                "{}",
                "{}",
            )
        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                listOf(delta),
                emptyList(),
            ),
        )
        val proposal = proposals.findAllByNoteId(f.noteId).proposals.single()
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = """{"contexts":[],"relations":[],"projectRelations":[{""" +
                """"source":{"proposalId":"${proposal.proposalId}","revision":${proposal.revision}},""" +
                """"target":{"type":"APPROVED","itemId":"${old.itemId}","revision":1},""" +
                """"kind":"REPLACES","label":"대체","definitionVersion":1,"judgment":"PROPOSED","endsTarget":true,""" +
                """"reason":"회의에서 바꿈","conditions":null,"citations":["$segmentId"]}]}""",
        )
        val review = fixtures.meetingReview(f.noteId)
        val itemId = review.items.single().itemId
        val itemRevision = review.items.single().revision
        val path = "/v1/notes/${f.noteId}/meeting-review"
        val choose = """{"expectedReviewVersion":${review.revision},"expectedItemRevision":$itemRevision,""" +
            """"decisions":[{"targetId":"${old.itemId}","decision":"END"}]}"""

        given().cookie(cookieName(), accessToken(f.user)).body(choose).patch("$path/items/$itemId").then()
            .statusCode(200)
            .body("data.items[0].replacements[0].decision", org.hamcrest.Matchers.equalTo("END"))

        given().cookie(cookieName(), accessToken(fixtures.addMember(f.workspace))).get(path).then().statusCode(200)
            .body("data.items[0].replacements[0].target.itemId", org.hamcrest.Matchers.equalTo(old.itemId))
            .body("data.items[0].replacements[0].target.content", org.hamcrest.Matchers.equalTo("옛 결정"))
            .body("data.items[0].replacements[0].target.noteTitle", org.hamcrest.Matchers.equalTo("이전 회의"))
            .body("data.items[0].replacements[0].decision", org.hamcrest.Matchers.equalTo("END"))
        val clear = """{"expectedReviewVersion":${review.revision + 1},"expectedItemRevision":${itemRevision + 1},""" +
            """"decisions":[{"targetId":"${old.itemId}","decision":null}]}"""
        given().cookie(cookieName(), accessToken(f.user)).body(clear).patch("$path/items/$itemId").then()
            .statusCode(200)
            .body("data.items[0].replacements[0].decision", org.hamcrest.Matchers.nullValue())
    }

    @Test
    fun `멤버 조회는 검토본을 만들지 않고 다른 프로젝트 접근을 허용하지 않습니다`() {
        val f = fixtures.memberWithNote()
        val path = "/v1/notes/${f.noteId}/meeting-review"
        for (invalid in listOf("not-a-tsid", "ZZZZZZZZZZZZZ")) {
            given().cookie(cookieName(), accessToken(f.user))
                .get("/v1/notes/$invalid/meeting-review").then().statusCode(404)
        }
        given().cookie(cookieName(), accessToken(f.user)).get(path).then().statusCode(404)
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val review = fixtures.meetingReview(f.noteId)
        val member = fixtures.addMember(f.workspace)
        val outsider = fixtures.memberWithNote()
        given().cookie(cookieName(), accessToken(member)).get(path).then().statusCode(200)
            .body("data.reviewId", org.hamcrest.Matchers.equalTo(review.id))
        given().cookie(cookieName(), accessToken(outsider.user)).get(path).then().statusCode(404)
    }

    @Test
    fun `요약 조회는 최신 분석 요청의 SUMMARY 영역 상태를 가르고 멤버가 아니면 찾을 수 없음으로 답합니다`() {
        val f = fixtures.memberWithNote()
        val path = "/v1/notes/${f.noteId}/meeting-review/summary"
        given().cookie(cookieName(), accessToken(f.user)).get(path).then().statusCode(200)
            .body("data.status", org.hamcrest.Matchers.equalTo("NOT_AVAILABLE"))
            .body("data.topics.size()", org.hamcrest.Matchers.equalTo(0))

        fixtures.meetingAnalysis(f.note, f.userId, relationsResult = RELATIONS, summary = MeetingRegionStatus.FAILED)
        given().cookie(cookieName(), accessToken(f.user)).get(path).then().statusCode(200)
            .body("data.status", org.hamcrest.Matchers.equalTo("FAILED"))
            .body("data.headline", org.hamcrest.Matchers.nullValue())

        fixtures.meetingReview(f.noteId)
        fixtures.meetingAnalysis(f.note, f.userId, relationsResult = RELATIONS, summaryResult = SUMMARY)
        val response = given().cookie(cookieName(), accessToken(fixtures.addMember(f.workspace)))
            .get(path).then().statusCode(200)
            .body("data.status", org.hamcrest.Matchers.equalTo("SUCCEEDED"))
            .body("data.resultVersion", org.hamcrest.Matchers.notNullValue())
            .body("data.headline.text", org.hamcrest.Matchers.equalTo("회의를 정리했다"))
            .body("data.headline.topics", org.hamcrest.Matchers.contains(1))
            .body("data.topics[0].title", org.hamcrest.Matchers.equalTo("일정"))
            .body("data.agendas[0].description[0].text", org.hamcrest.Matchers.equalTo("옛 설명 첫 줄\n둘째 줄"))
            .body("data.agendas[0].sentences[0].text", org.hamcrest.Matchers.equalTo("옛 설명 첫 줄\n둘째 줄"))
            .body("data.agendas[0].memberships.size()", org.hamcrest.Matchers.equalTo(0))
            .extract().asString()
        // 실제 HTTP 응답을 소비자 pair 검사에 넘깁니다. 합성 fixture만 포함합니다.
        Files.createDirectories(Path.of("build/pair"))
        Files.writeString(Path.of("build/pair/legacy-summary.json"), response)

        val outsider = fixtures.memberWithNote()
        given().cookie(cookieName(), accessToken(outsider.user)).get(path).then().statusCode(404)
    }

    @Test
    fun `사람 추가는 원본 없음과 담당 기한을 보존하고 멤버 누구나 쓰며 오래된 CAS 를 거절합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        fixtures.meetingReview(f.noteId)
        val path = "/v1/notes/${f.noteId}/meeting-review/items"
        val body = """{"expectedReviewVersion":1,"kind":"ACTION_ITEM","content":"직접 추가",
            "assignee":{"type":"USER","id":"${f.userId}"},"due":"2026-09-18"}"""
        // 시작자가 아닌 멤버의 쓰기는 전에 403 이었다. 이제 통과하고, **그 다음 쓰기가 CAS 로
        // 막힌다** — 판이 올라갔기 때문이다. 권한 게이트가 가려서 이 경합이 안 보이던 자리다.
        val other = fixtures.addMember(f.workspace)
        given().cookie(cookieName(), accessToken(other)).body(body).post(path).then().statusCode(201)
        given().cookie(cookieName(), accessToken(f.user)).body(body).post(path).then().statusCode(409)
        given().cookie(cookieName(), accessToken(f.user))
            .body(body.replace("\"expectedReviewVersion\":1", "\"expectedReviewVersion\":2")).post(path)
            .then().statusCode(201)
            .body("data.reviewVersion", org.hamcrest.Matchers.equalTo(3))
            .body("data.items[0].assignee.name", org.hamcrest.Matchers.equalTo(f.user.name))
        val item = get(f.userId, f.noteId).items.last()
        assertThat(item.originalProposalRef).isNull()
        assertThat(item.authoredByUserId).isEqualTo(f.userId)
        assertThat(item.assignee).isEqualTo(Assignee.user(f.userId))
        assertThat(item.due).isEqualTo(LocalDate.parse("2026-09-18"))
        given().cookie(cookieName(), accessToken(f.user)).body(body).post(path).then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFLICT"))
        // 통과한 쓰기 둘만 남는다 — 막힌 CAS 쓰기 둘은 아무것도 안 만들었다.
        assertThat(get(f.userId, f.noteId).items).hasSize(2)
    }

    @Test
    fun `확정된 검토본의 추가와 수정은 판 충돌과 다른 코드로 거절하고 확정 전 낡은 판은 판 충돌 코드를 유지합니다`() {
        val stale = fixtures.memberWithNote()
        stale.note.startMeetingBy(stale.userId)
        stale.note.endMeeting(Instant.now())
        notes.save(stale.note)
        val open = fixtures.meetingReview(stale.noteId)
        val staleItems = "/v1/notes/${stale.noteId}/meeting-review/items"
        val staleAdd = """{"expectedReviewVersion":${open.revision},"kind":"DECISION","content":"직접 추가"}"""
        given().cookie(cookieName(), accessToken(stale.user)).body(staleAdd).post(staleItems).then().statusCode(201)
        given().cookie(cookieName(), accessToken(stale.user)).body(staleAdd).post(staleItems).then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFLICT"))
        val added = get(stale.userId, stale.noteId).items.single()
        given().cookie(cookieName(), accessToken(stale.user))
            .body(
                """{"expectedReviewVersion":${open.revision},"expectedItemRevision":${added.revision},"content":"고침"}""",
            )
            .patch("$staleItems/${added.itemId}").then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFLICT"))

        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        fixtures.approvedNodes(f, ProposalKind.DECISION to "확정된 결정")
        val review = get(f.userId, f.noteId)
        val items = "/v1/notes/${f.noteId}/meeting-review/items"
        given().cookie(cookieName(), accessToken(f.user))
            .body("""{"expectedReviewVersion":${review.revision},"kind":"DECISION","content":"직접 추가"}""")
            .post(items).then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFIRMED"))
        val item = review.items.single()
        given().cookie(cookieName(), accessToken(f.user))
            .body(
                """{"expectedReviewVersion":${review.revision},"expectedItemRevision":${item.revision},"content":"고침"}""",
            )
            .patch("$items/${item.itemId}").then().statusCode(409)
            .body("error.code", org.hamcrest.Matchers.equalTo("MEETING_REVIEW_CONFIRMED"))
        assertThat(get(f.userId, f.noteId).items).hasSize(1)
    }

    @Test
    fun `주제 번호를 실어 추가하면 요약의 그 주제 members 에 서고 없는 번호는 400 이며 번호 없이 추가하면 요약이 그대로입니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val review = fixtures.meetingReview(f.noteId)
        fixtures.meetingAnalysis(f.note, f.userId, relationsResult = RELATIONS, summaryResult = SUMMARY)
        val items = "/v1/notes/${f.noteId}/meeting-review/items"
        val summary = "/v1/notes/${f.noteId}/meeting-review/summary"
        fun body(version: Long, topic: String) =
            """{"expectedReviewVersion":$version,"kind":"DECISION","content":"직접 추가"$topic}"""

        given().cookie(
            cookieName(),
            accessToken(f.user),
        ).body(body(review.revision, ""","topicOrdinal":9""")).post(items)
            .then().statusCode(400)
        given().cookie(cookieName(), accessToken(f.user)).get(summary).then().statusCode(200)
            .body("data.topics[0].members.size()", org.hamcrest.Matchers.equalTo(0))

        given().cookie(cookieName(), accessToken(f.user)).body(body(review.revision, "")).post(items)
            .then().statusCode(201)
        given().cookie(cookieName(), accessToken(f.user)).get(summary).then().statusCode(200)
            .body("data.topics[0].members.size()", org.hamcrest.Matchers.equalTo(0))

        given().cookie(cookieName(), accessToken(f.user))
            .body(body(review.revision + 1, ""","topicOrdinal":1""")).post(items).then().statusCode(201)
        val added = get(f.userId, f.noteId).items.last().itemId
        given().cookie(cookieName(), accessToken(f.user)).get(summary).then().statusCode(200)
            .body("data.topics[0].members.size()", org.hamcrest.Matchers.equalTo(1))
            .body("data.topics[0].members[0].itemId", org.hamcrest.Matchers.equalTo(added))
    }

    @Test
    fun `수정은 담당 기한 생략과 해제를 구분하고 잘못된 입력과 판 충돌을 보존합니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(Instant.now())
        notes.save(f.note)
        val session = fixtures.session(f.noteId)
        val segment = TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "금요일까지 합니다", 0, 1_000)
        segments.save(segment.apply { assignSpeaker("S1") })
        val review = fixtures.meetingReview(f.noteId)
        val added = add(
            f.userId,
            f.noteId,
            review.revision,
            ProposalKind.ACTION_ITEM,
            "기존 내용",
            assignee = Assignee.user(f.userId),
            due = LocalDate.parse("2026-09-18"),
        )
        val itemId = added.items.single().itemId
        val path = "/v1/notes/${f.noteId}/meeting-review/items/$itemId"
        val target = TSID.Factory.getTsid()
        for (change in listOf(
            "\"decisions\":null",
            "\"decisions\":[{\"targetId\":\"not-a-tsid\",\"decision\":\"END\"}]",
            "\"decisions\":[{\"targetId\":\"$target\"}]",
            "\"decisions\":[{\"targetId\":\"$target\",\"decision\":\"END\"},{\"targetId\":\"$target\",\"decision\":\"KEEP\"}]",
            "\"content\":null",
            "\"included\":null",
            "\"content\":\" \"",
            "\"assignee\":{\"type\":\"USER\"}",
            "\"assignee\":{\"type\":\"USER\",\"id\":\"${TSID.Factory.getTsid()}\"}",
            "\"assignee\":{\"type\":\"SPEAKER_LABEL\",\"label\":\"ZZ\"}",
            "\"due\":\"다음 회의 전\"",
        )) {
            val body = """{"expectedReviewVersion":2,"expectedItemRevision":1,$change}"""
            given().cookie(cookieName(), accessToken(f.user)).body(body).patch(path).then().statusCode(400)
            assertThat(get(f.userId, f.noteId)).isEqualTo(added)
        }
        val clear = """{"expectedReviewVersion":2,"expectedItemRevision":1,"assignee":null,"included":false}"""
        given().cookie(cookieName(), accessToken(f.user)).body(clear).patch(path).then().statusCode(200)
        val changed = get(f.userId, f.noteId)
        assertThat(changed.revision).isEqualTo(3)
        assertThat(changed.items.single().revision).isEqualTo(2)
        assertThat(changed.items.single().assignee).isNull()
        assertThat(changed.items.single().due).isEqualTo(LocalDate.parse("2026-09-18"))
        assertThat(changed.items.single().included).isFalse()
        given().cookie(cookieName(), accessToken(f.user)).body(clear).patch(path).then().statusCode(409)
        val restore = """{"expectedReviewVersion":3,"expectedItemRevision":2,"included":true,
            "assignee":{"type":"SPEAKER_LABEL","label":"S1"}}"""
        given().cookie(cookieName(), accessToken(f.user)).body(restore).patch(path).then().statusCode(200)
            .body("data.items[0].assignee.noteId", org.hamcrest.Matchers.equalTo(f.noteId))
            .body("data.items[0].assignee.label", org.hamcrest.Matchers.equalTo("S1"))
        assertThat(get(f.userId, f.noteId).items.single().included).isTrue()
    }

    private companion object {
        const val RELATIONS = """{"contexts":[],"relations":[]}"""
        const val SUMMARY =
            """{"clusters":[{"ordinal":1,"agenda":null,"center":null,"members":[],"relations":[],"also":[],""" +
                """"signals":{"proposals":0,"conclusions":0,"open":0,"agendaSequence":null}}],""" +
                """"headline":{"text":"회의를 정리했다","clusters":[1]},""" +
                """"lead":[{"text":"일정을 정했다","clusters":[1]}],""" +
                """"paragraphs":[{"ordinal":1,"topic":"일정","slots":{"decisions":[],"actions":[],"issues":[],""" +
                """"observations":[]},"sentences":[{"text":"옛 설명 첫 줄\n둘째 줄","proposals":[],"relations":[]}],"open":[]}]}"""
    }
}
