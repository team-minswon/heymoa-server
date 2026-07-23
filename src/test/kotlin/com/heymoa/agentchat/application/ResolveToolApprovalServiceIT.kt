package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ResolveToolApprovalServiceIT(
    private val service: ResolveToolApprovalService,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val endMeetingService: EndMeetingService,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    /**
     * MockWebServer는 클래스 스코프라 응답 큐와 기록 큐가 테스트 간에 이어진다. requestCount만 검증하는
     * 동시성 케이스는 요청을 소비하지 않으므로, 그 잔여를 뒤 테스트의 takeRequest()가 집어 엉뚱한 경로를
     * 검증한다(실행 순서에 따라 로컬은 통과하고 CI만 깨졌다). 매 테스트 시작 시 양쪽을 비운다.
     */
    @BeforeEach
    fun drainMockServer() {
        server.dispatcher = QueueDispatcher()
        while (server.takeRequest(1, TimeUnit.MILLISECONDS) != null) {
            // 기록 큐가 빌 때까지 버린다.
        }
    }

    @Test
    fun `승인을 AI로 중계하고 row는 RESOLVING으로 남긴다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/internal/v1/agent-chats/$chatId/approvals/$APPROVAL_ID")
        assertThat(request.body.readUtf8()).isEqualTo("""{"decision":"APPROVED"}""")
        // AI 호출 직전에 PENDING을 claim한다 — 확정(APPROVED/REJECTED)의 단일 출처는 여전히 스트림 tee다.
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
    }

    @Test
    fun `공유 챗봇 승인도 현재 노트 멤버십·회의 ACTIVE를 통과하면 AI로 중계된다`() {
        val f = saveFixture()
        startMeeting(f)
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")

        assertThat(server.takeRequest().path).isEqualTo("/internal/v1/agent-chats/$chatId/approvals/$APPROVAL_ID")
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
    }

    @Test
    fun `입력자가 아니면 403이고 AI를 호출하지 않는다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        val before = server.requestCount

        assertThatThrownBy { service("0000000000000", chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(NotApprovalOwnerException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `워크스페이스에서 제외된 유저의 개인 챗 승인은 거부되고 AI를 호출하지 않는다`() {
        // 승인은 스트림 밖 별도 요청이라 요청 생성 시점 권한만 믿으면 탈퇴자가 쓰기 도구를 승인할 수 있다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        removeFromWorkspace(f.userId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `워크스페이스에서 제외된 유저의 공유 챗 승인은 거부되고 AI를 호출하지 않는다`() {
        val f = saveFixture()
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        removeFromWorkspace(f.userId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `없는 approvalId면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, "no-such-approval", "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `chatId가 일치하지 않으면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, OTHER_CHAT_ID, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `PENDING이 아니면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val resolved = ToolApproval.create(APPROVAL_ID, chatId, f.userId, "linear.create_issue", null)
        resolved.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(resolved)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "REJECTED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `비입력자여도 비PENDING이면 403이 아니라 404다`() {
        // 검증 순서 회귀 방지 — 403을 먼저 주면 approval의 존재·처리 상태가 비입력자에게 새어 나간다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val otherUserId = saveFixture().userId
        val resolved = ToolApproval.create(APPROVAL_ID, chatId, f.userId, "linear.create_issue", null)
        resolved.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(resolved)

        assertThatThrownBy { service(otherUserId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    @Test
    fun `expireIfPending은 이미 확정된 승인을 되돌리지 않는다`() {
        // 만료는 relay 종료·watchdog이 부르는 추정 정리라 스트림이 확정한 결과와 겹칠 수 있다.
        // detached merge였다면 APPROVED가 EXPIRED로 되돌아간다(lost update) — 조건부 UPDATE 검증.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val approval = savePendingApproval(f.userId, chatId)
        approval.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(approval)

        val expired = toolApprovalRepository.expireIfPending(APPROVAL_ID)

        assertThat(expired).isFalse()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `중복 승인의 두 번째는 claim에 실패해 404고 AI를 호출하지 않는다`() {
        // 더블 클릭: 첫 요청이 PENDING을 RESOLVING으로 claim하고 AI를 호출한다. 두 번째는 claim에
        // 실패하므로 AI 호출 자체가 없다(예전에는 둘 다 호출돼 두 번째가 AI 404를 받았다).
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")
        server.takeRequest()
        val after = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(after)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)

        // claim 후 도착한 스트림 확정은 RESOLVING에서 정상적으로 APPROVED + TOOL tee를 만든다.
        val teed = mutableListOf<List<String?>>()
        toolApprovalEventHandler.handle(
            chatId,
            f.userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"$APPROVAL_ID","decision":"APPROVED"}""",
            emptyMap(),
        ) { content, toolName, decision, status, url -> teed += listOf(content, toolName, decision, status, url) }

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(teed).containsExactly(
            listOf("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", "APPROVED", null, null),
        )
    }

    @Test
    fun `AI 404를 받으면 row는 RESOLVING으로 남는다`() {
        // PENDING 복구 금지 — 재개 불가한 승인을 다시 누를 수 있게 되고, EXPIRED로 만들면 뒤늦게
        // 도착한 resolved tee가 살아 있는 확정을 잃는다. 정리는 watchdog(상한 초과) 몫이다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(404))

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        server.takeRequest()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
    }

    @Test
    fun `중계가 5xx로 실패해도 claim을 되돌리지 않아 재승인이 막힌다`() {
        // 5xx·타임아웃은 AI가 도구를 실행했는지 알 수 없는 결과다. PENDING으로 되돌리면 승인 카드가
        // 다시 떠 같은 쓰기 도구가 두 번 실행될 수 있다 — 중복 실행이 승인 한 건을 잃는 것보다 비싸다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(503))

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(AgentChatStreamException::class.java)
        server.takeRequest()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)

        // 두 번째 시도는 claim에 실패해 AI를 다시 부르지 않는다. 회수는 watchdog(상한 초과) 몫이다.
        val before = server.requestCount
        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)
        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `검증 통과 뒤 만료된 승인은 claim에 실패해 404고 AI를 호출하지 않는다`() {
        // 검사와 AI 호출 사이에 relay의 finally·watchdog이 끼어드는 경합. 읽기 검사만 있으면 도구는
        // 실행되는데 스트림은 이미 끝나 tool_approval_resolved를 받을 수 없어 이력이 통째로 유실된다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        val before = server.requestCount

        assertThat(toolApprovalRepository.expireIfPending(APPROVAL_ID)).isTrue()
        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        // claim은 PENDING에만 걸린다 — 만료된 row는 원자적으로 배제된다(읽기 검사와 무관하게).
        assertThat(toolApprovalRepository.claimForResolution(APPROVAL_ID, staleBefore())).isFalse()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.EXPIRED)
    }

    @Test
    fun `동시에 들어온 두 승인 중 하나만 claim에 성공해 AI를 호출한다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))
        val before = server.requestCount
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.mapNotNull { it.exceptionOrNull() })
                .allMatch { it is ApprovalNotFoundException }
        } finally {
            executor.shutdownNow()
        }

        assertThat(server.requestCount).isEqualTo(before + 1)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
    }

    @Test
    fun `대기 상한을 넘긴 PENDING은 404이고 AI를 호출하지 않는다`() {
        // 프로세스가 죽어 relay의 정리가 못 돌면 row가 영구 PENDING이다 — status만 보면 영원히
        // 승인 가능해 보이지만 재개할 스트림이 없다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        backdate(APPROVAL_ID)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        // 읽기 검사만이 아니라 claim 자체가 상한을 본다 — 검사 후 노트 락을 기다리는 동안 상한을
        // 넘겨도(watchdog이 아직 EXPIRED로 안 바꿔 status는 PENDING) 여기서 배제된다.
        assertThat(toolApprovalRepository.claimForResolution(APPROVAL_ID, staleBefore())).isFalse()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /** 대기 상한(300초)을 넘긴 것으로 만든다 — createdAt은 @CreatedDate라 JPA로는 못 바꾼다. */
    private fun backdate(approvalId: String) {
        jdbcTemplate.update(
            "update agent_chat_approvals set created_at = ? where id = ?",
            Timestamp.from(Instant.now().minus(ToolApproval.WAIT_TIMEOUT).minusSeconds(1)),
            approvalId,
        )
    }

    private fun saveFixture(): MemberFixture = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    private fun savePersonalChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화")).id,
    )

    @Test
    fun `회의가 끝난 공유 챗봇 승인은 거부되고 AI를 호출하지 않는다`() {
        // 승인은 스트림 밖 요청이라 그 사이 회의가 끝날 수 있다. 여기서 막지 않으면 도구는 실행되고
        // tee만 실패해 외부 변경이 히스토리에 남지 않는다 — 입력 경로(relay)와 게이트를 맞춘다.
        val f = saveFixture()
        startMeeting(f)
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        endMeeting(f)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(MeetingNotActiveException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `승인 검증과 회의 종료가 경합해도 결과가 갈리지 않는다`() {
        // 검증(ACTIVE)과 claim이 노트 행 락을 잡은 한 트랜잭션이라 EndMeetingService와 직렬화된다 —
        // 승인이 이겼으면 AI로 중계됐고, 종료가 이겼으면 409로 끊기며 AI를 호출하지 않는다.
        val f = saveFixture()
        startMeeting(f)
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))
        val before = server.requestCount
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val approve = executor.submit(
                Callable {
                    start.await()
                    runCatching { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
                },
            )
            val end = executor.submit(
                Callable {
                    start.await()
                    endMeetingService(f.userId, f.noteId)
                },
            )
            start.countDown()
            val approved = approve.get()
            end.get()

            if (approved.isSuccess) {
                assertThat(server.requestCount).isEqualTo(before + 1)
                assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
            } else {
                assertThat(approved.exceptionOrNull()).isInstanceOf(MeetingNotActiveException::class.java)
                assertThat(server.requestCount).isEqualTo(before)
                // 검증에서 끊겼으므로 claim도 걸리지 않는다 — 승인은 그대로 PENDING이다.
                assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    /** claim의 대기 상한 인자 — 프로덕션 호출부(ToolApprovalResolutionHandler)와 같은 값. */
    private fun staleBefore(): Instant = Instant.now().minus(ToolApproval.WAIT_TIMEOUT)

    private fun startMeeting(f: MemberFixture) = mutateNote(f) { it.startMeetingBy(f.userId) }

    private fun endMeeting(f: MemberFixture) = mutateNote(f) { it.endMeetingBy(f.userId) }

    private fun mutateNote(f: MemberFixture, block: (Note) -> Unit) {
        val note = requireNotNull(noteJpaRepository.findByIdOrNull(f.noteId))
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun saveSharedChat(f: MemberFixture): String = requireNotNull(
        noteSharedChatJpaRepository.saveAndFlush(NoteSharedChat.create(f.noteId, f.workspaceId)).id,
    )

    private fun removeFromWorkspace(userId: String) {
        memberJpaRepository.deleteAll(memberJpaRepository.findAll().filter { it.userId == userId })
        memberJpaRepository.flush()
    }

    private fun savePendingApproval(userId: String, chatId: String): ToolApproval = toolApprovalJpaRepository
        .saveAndFlush(ToolApproval.create(APPROVAL_ID, chatId, userId, "linear.create_issue", "Linear 이슈 생성"))

    private fun approval(): ToolApproval = requireNotNull(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID))

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP1"

        /** 어떤 챗에도 속하지 않는 13자리 id — chatId 불일치(404) 검증용. */
        private const val OTHER_CHAT_ID = "0K9GVJT2C4Q2B"

        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
