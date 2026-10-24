package com.heymoa.support.docs

import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath

/**
 * `NoteResponse` 계열의 응답 필드. **문서화 테스트 둘이 같은 응답을 낸다** —
 * 노트 CRUD 와 회의 종료다. 두 벌로 적으면 한쪽만 고쳐져 계약이 갈린다.
 */
object NoteDocumentation {
    private const val ACTIVE_SESSION_STARTED_AT = "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)"
    private const val PAUSED_AT =
        "중지 시각. 실제로 녹음이 시작된 마지막 전사 세션의 종료 시각이고, 녹음 없이 끝난 시도(READY 만료)는 세지 않는다. meetingStatus 가 PAUSED 가 아니면 null"

    /** 참여자 사진 예시. 문서와 문서를 찍는 테스트가 같은 값을 쓰게 한 자리에 둔다. */
    const val PARTICIPANT_IMAGE = "https://cdn.example.com/avatars/hong.png"

    fun baseNoteFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        tsidField("$prefix.projectId", "프로젝트의 13자리 TSID", DocsFixtures.PROJECT_ID),
        fieldWithPath("$prefix.title")
            .description("노트 제목")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.NOTE_TITLE, maxLength = 200),
        instantField("$prefix.createdAt", "노트 생성 시각"),
        instantField("$prefix.updatedAt", "노트 수정 시각"),
    )

    /**
     * 노트 상세만 싣는다. 목록은 `NoteListProjection` 이 따로 서고 그쪽에는 이 둘이 없다 —
     * 목록을 워크스페이스 단위로 세우는 일이 별건이라 한꺼번에 넓히지 않았다.
     */
    fun noteScopeFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("$prefix.projectName")
            .description("프로젝트 이름. 노트 하나만 받은 화면이 프로젝트를 다시 조회하지 않게 싣는다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, minLength = 1, maxLength = 100),
    )

    /**
     * **`null` 인 필드는 타입이 `NULL` 로 잡힌다.** restdocs 가 실제 payload 의 값으로 타입을
     * 보기 때문에, 진행 중 회의(`meetingEndedAt` 없음)와 끝난 회의(활성 세션 없음)가 같은
     * 서술을 못 쓴다. 예시를 억지로 채우면 계약이 거짓말하므로 어느 쪽이 빈지를 받는다.
     */
    fun noteResponseFields(
        prefix: String,
        endedAtIsNull: Boolean = true,
        activeSessionIsNull: Boolean = false,
        autoEndIsNull: Boolean = true,
    ): List<FieldDescriptor> = baseNoteFields(prefix) +
        noteScopeFields(prefix) + listOf(
            fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
                type = JsonFieldType.STRING,
                example = "IN_PROGRESS",
                enumValues = MeetingStatus.entries.map { it.name },
            ),
            instantField(
                "$prefix.meetingStartedAt",
                "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)",
                nullable = true,
            ),
            if (endedAtIsNull) {
                nullableInstantField(
                    "$prefix.meetingEndedAt",
                    "서버가 찍은 회의 종료 시각 (안 끝났으면 null). 없는 동안 화면이 브라우저의 Date.now() 로 지어냈다",
                )
            } else {
                instantField(
                    "$prefix.meetingEndedAt",
                    "서버가 찍은 회의 종료 시각 (안 끝났으면 null). 없는 동안 화면이 브라우저의 Date.now() 로 지어냈다",
                    nullable = true,
                )
            },
            recordedDurationField("$prefix.recordedDurationMs", 6_500),
            if (activeSessionIsNull) {
                nullableInstantField(
                    "$prefix.activeSessionStartedAt",
                    "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
                )
            } else {
                instantField(
                    "$prefix.activeSessionStartedAt",
                    "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
                    nullable = true,
                )
            },
        ) + meetingStartedByFields(prefix) + participantFields(prefix) + noteContextFields(prefix) +
        autoEndFields(prefix, parentIsNull = autoEndIsNull) + nullableInstantField("$prefix.pausedAt", PAUSED_AT)

    fun notStartedNoteResponseFields(prefix: String): List<FieldDescriptor> = baseNoteFields(prefix) +
        noteScopeFields(prefix) + listOf(
            fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
                type = JsonFieldType.STRING,
                example = "NOT_STARTED",
                enumValues = MeetingStatus.entries.map { it.name },
            ),
            nullableInstantField("$prefix.meetingStartedAt", "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)"),
            nullableInstantField("$prefix.meetingEndedAt", "서버가 찍은 회의 종료 시각 (안 끝났으면 null)"),
            recordedDurationField("$prefix.recordedDurationMs", 0),
            nullableInstantField(
                "$prefix.activeSessionStartedAt",
                "현재 ACTIVE 전사 세션의 시작 시각 (READY 또는 활성 세션이 없으면 null)",
            ),
        ) + meetingStartedByFields(prefix, parentIsNull = true) + participantFields(prefix) +
        noteContextFields(prefix) + autoEndFields(prefix) + nullableInstantField("$prefix.pausedAt", PAUSED_AT)

    /**
     * 자동 종료 예정·결과(PRO-67 I19). 예고된 중지 중 노트면 `scheduledAt` 만, 시스템이 종료한 노트면 나머지가 있다.
     * 후속 행이 없거나 사람이 종료한 노트는 `autoEnd` 가 null 이다.
     */
    fun autoEndFields(prefix: String, parentIsNull: Boolean = true): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.autoEnd")
            .description("자동 종료 예정·결과. 후속 조치 행이 없거나 사람이 종료한 노트는 null")
            .docsField(if (parentIsNull) JsonFieldType.NULL else JsonFieldType.OBJECT, nullable = true),
        fieldWithPath("$prefix.autoEnd.scheduledAt").optional()
            .description("자동 종료 예정 시각. 중지 중이고 자동 종료가 예고된 회의만 있다(약속하는 값이라 뒤로만 움직인다)")
            .docsField(JsonFieldType.STRING, nullable = true, contractRequired = true, format = "date-time"),
        fieldWithPath("$prefix.autoEnd.endedBy").optional()
            .description("회의를 종료한 주체. 자동 종료면 SYSTEM")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = "SYSTEM",
                enumValues = MeetingEndedBy.entries.map { it.name },
            ),
        fieldWithPath("$prefix.autoEnd.reason").optional()
            .description("시스템이 종료한 사유. PAUSE_TIMEOUT = 마지막 중지 후 정한 영업일이 지남")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = "PAUSE_TIMEOUT",
                enumValues = MeetingEndReason.entries.map { it.name },
            ),
        fieldWithPath("$prefix.autoEnd.pausedAt").optional()
            .description("자동 종료의 기준이 된 마지막 중지 시각")
            .docsField(JsonFieldType.STRING, nullable = true, contractRequired = true, format = "date-time"),
        fieldWithPath("$prefix.autoEnd.pausedBusinessDays").optional()
            .description("중지부터 자동 종료까지 지난 영업일 수(KST 월~금)")
            .docsField(JsonFieldType.NUMBER, nullable = true, contractRequired = true, example = 3),
    )

    /** 사용자가 적은 회의 맥락. 안 적었으면 둘 다 null. */
    fun noteContextFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.contextTopic")
            .description("회의 주제(한 줄). 전사 인식에 가장 크게 반영된다. 안 적었으면 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = "분기 로드맵 점검", maxLength = 200),
        fieldWithPath("$prefix.contextBackground")
            .description("회의 배경(여러 줄). 전사 인식에 참고로 쓰인다. 안 적었으면 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = "3분기 출시 일정과 담당자를 정한다.", maxLength = 1000),
    )

    /** [paused] 면 중지된 노트 예시다 — 활성 세션 시각이 null 이고 중지 시각이 있다. 아니면 그 반대다. */
    fun noteListResponseFields(prefix: String, paused: Boolean = false): List<FieldDescriptor> =
        baseNoteFields(prefix) + listOf(
            fieldWithPath("$prefix.projectName")
                .description("그 노트가 속한 프로젝트 이름. 워크스페이스 단위 조회에서 노트마다 다르다")
                .docsField(JsonFieldType.STRING, example = DocsFixtures.PROJECT_NAME, minLength = 1, maxLength = 100),
            fieldWithPath("$prefix.meetingStatus").description("회의 상태").docsField(
                type = JsonFieldType.STRING,
                example = "IN_PROGRESS",
                enumValues = MeetingStatus.entries.map { it.name },
            ),
            instantField(
                "$prefix.meetingStartedAt",
                "최초 ACTIVE 전사 세션의 시작 시각 (한 번도 ACTIVE가 아니면 null)",
                nullable = true,
            ),
            instantField("$prefix.lastRecordedAt", "가장 최근 종료된 전사 세션의 시작 시각", nullable = true),
            recordedDurationField("$prefix.recordedDurationMs", 6_500),
            if (paused) {
                nullableInstantField("$prefix.activeSessionStartedAt", ACTIVE_SESSION_STARTED_AT)
            } else {
                instantField("$prefix.activeSessionStartedAt", ACTIVE_SESSION_STARTED_AT, nullable = true)
            },
            if (paused) {
                instantField("$prefix.pausedAt", PAUSED_AT, nullable = true)
            } else {
                nullableInstantField("$prefix.pausedAt", PAUSED_AT)
            },
        ) + meetingStartedByFields(prefix) + participantFields(prefix)

    fun meetingStartedByFields(prefix: String, parentIsNull: Boolean = false): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.meetingStartedBy")
            .description("회의 시작자 (녹음을 최초로 시작한 유저, 녹음 전이면 null)")
            .docsField(if (parentIsNull) JsonFieldType.NULL else JsonFieldType.OBJECT, nullable = true),
        fieldWithPath("$prefix.meetingStartedBy.userId").optional()
            .description("회의 시작자의 13자리 TSID")
            .docsField(
                JsonFieldType.STRING,
                contractRequired = true,
                example = DocsFixtures.MEMBER_ID,
                pattern = DocsFixtures.TSID_PATTERN,
            ),
        fieldWithPath("$prefix.meetingStartedBy.name").optional()
            .description("회의 시작자 이름")
            .docsField(JsonFieldType.STRING, contractRequired = true, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.meetingStartedBy.email").optional()
            .description("회의 시작자 이메일")
            .docsField(JsonFieldType.STRING, contractRequired = true, example = DocsFixtures.MEMBER_EMAIL),
        fieldWithPath("$prefix.meetingStartedBy.image").optional()
            .description("회의 시작자 프로필 이미지 URL (없으면 null)")
            .docsField(JsonFieldType.STRING, nullable = true, contractRequired = true, example = PARTICIPANT_IMAGE),
    )

    /**
     * 계정 참여자와 계정 없는 임시 참여자가 한 배열에 섞입니다. 예제도 그렇게 두었기 때문에
     * `userId`·`guestId`·`email`·`image`가 원소마다 있고 없고 하는데, REST Docs는 **배열 원소
     * 일부가 null이면 그 경로를 「없다」로 판정**합니다. 그래서 스니펫 검증상 optional이지만
     * 실제 응답은 키를 빼지 않고 `null`을 내보내므로 계약에서는 required입니다.
     */
    fun participantFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath("$prefix.participants")
            .description("회의 참여자 목록. 워크스페이스 멤버와 계정 없는 임시 참여자가 섞여 이름 오름차순이다. 없으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField(
            "$prefix.participants[].participantId",
            "참여 기록의 13자리 TSID. 화자 지정이 가리키는 값이다",
            DocsFixtures.PARTICIPANT_ID,
        ),
        tsidField(
            "$prefix.participants[].userId",
            "계정 참여자의 13자리 TSID (임시 참여자면 null)",
            DocsFixtures.MEMBER_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        tsidField(
            "$prefix.participants[].guestId",
            "임시 참여자의 13자리 TSID (계정 참여자면 null)",
            DocsFixtures.GUEST_ID,
            optional = true,
            nullable = true,
            contractRequired = true,
        ),
        fieldWithPath("$prefix.participants[].name")
            .description("참여자 이름. 계정 이름이거나 임시 참여자 이름이며 항상 있다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
        fieldWithPath("$prefix.participants[].email").optional()
            .description("참여자 이메일 (임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = DocsFixtures.MEMBER_EMAIL,
            ),
        fieldWithPath("$prefix.participants[].image").optional()
            .description("참여자 프로필 이미지 URL (없거나 임시 참여자면 null)")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                contractRequired = true,
                example = PARTICIPANT_IMAGE,
            ),
    )

    fun nullableInstantField(path: String, description: String): FieldDescriptor = fieldWithPath(path)
        .description(description)
        .docsField(
            JsonFieldType.NULL,
            nullable = true,
            format = "date-time",
            example = DocsFixtures.OCCURRED_AT.toString(),
        )

    fun recordedDurationField(path: String, example: Long): FieldDescriptor = fieldWithPath(path)
        .description(
            "회의 축의 끝(ms). 시작한 세션마다 원점 + 길이(봉인된 캡처 길이, 없으면 벽시계) 중 가장 늦은 자리이고, " +
                "진행 중 세션은 원점까지만 센다(그 뒤는 activeSessionStartedAt 부터). 시작한 세션이 없으면 0",
        )
        .docsField(JsonFieldType.NUMBER, example = example, format = "int64", minimum = 0)
}
