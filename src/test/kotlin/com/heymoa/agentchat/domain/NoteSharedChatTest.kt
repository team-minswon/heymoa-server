package com.heymoa.agentchat.domain

import com.heymoa.agentchat.application.exception.ChatLockedException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteSharedChatTest :
    DescribeSpec({
        val noteId = "0HZX2K7M9Q4AF"
        val workspaceId = "0HZX2K7M9Q4AA"
        val userId = "0HZX2K7M9Q4AB"
        val otherUserId = "0HZX2K7M9Q4AC"
        val now = Instant.parse("2026-07-22T00:00:00Z")

        describe("create는") {
            it("잠금 없는 상태로 생성된다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.noteId shouldBe noteId
                chat.workspaceId shouldBe workspaceId
                chat.lockedByUserId shouldBe null
                chat.lockExpiresAt shouldBe null
                chat.isLockedAt(now) shouldBe false
            }
        }

        describe("acquireLock은") {
            it("잠금이 비어 있으면 획득한다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)
                chat.lockedByUserId shouldBe userId
                chat.lockExpiresAt shouldBe now.plusSeconds(300)
            }

            it("잠금이 만료됐으면 다른 유저가 획득한다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                val afterExpiry = now.plusSeconds(301)
                chat.acquireLock(otherUserId, afterExpiry, 300)

                chat.lockedByUserId shouldBe otherUserId
                chat.lockExpiresAt shouldBe afterExpiry.plusSeconds(300)
            }

            it("본인이 만료 전 잠금을 보유 중이어도 재획득을 거부한다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                // 허용하면 먼저 시작한 스트림의 해제가 두 번째 스트림의 잠금을 지운다.
                shouldThrow<ChatLockedException> {
                    chat.acquireLock(userId, now.plusSeconds(10), 300)
                }
                chat.lockExpiresAt shouldBe now.plusSeconds(300)
            }

            it("타인이 만료 전 잠금을 보유 중이면 ChatLockedException을 던진다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                shouldThrow<ChatLockedException> {
                    chat.acquireLock(otherUserId, now.plusSeconds(1), 300)
                }
                chat.lockedByUserId shouldBe userId
            }
        }

        describe("renewLockBy는") {
            it("자신이 획득한 세대면 만료를 미루고 새 세대를 돌려준다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                val renewed = chat.renewLockBy(userId, requireNotNull(chat.lockExpiresAt), now.plusSeconds(60), 300)

                renewed shouldBe now.plusSeconds(360)
                chat.lockExpiresAt shouldBe now.plusSeconds(360)
            }

            it("만료 후 남이 재획득한 세대는 연장하지 않는다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)
                val staleGeneration = requireNotNull(chat.lockExpiresAt)
                val afterExpiry = now.plusSeconds(301)
                chat.acquireLock(otherUserId, afterExpiry, 300)

                chat.renewLockBy(userId, staleGeneration, afterExpiry, 300) shouldBe null

                chat.lockedByUserId shouldBe otherUserId
                chat.lockExpiresAt shouldBe afterExpiry.plusSeconds(300)
            }
        }

        describe("releaseLock은") {
            it("잠금을 비운다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                chat.releaseLock()

                chat.lockedByUserId shouldBe null
                chat.lockExpiresAt shouldBe null
            }
        }

        describe("releaseLockBy는") {
            it("자신이 획득한 세대면 해제한다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                chat.releaseLockBy(userId, requireNotNull(chat.lockExpiresAt)) shouldBe true

                chat.lockedByUserId shouldBe null
            }

            it("만료 후 같은 유저가 재획득한 세대는 건드리지 않는다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)
                val staleGeneration = requireNotNull(chat.lockExpiresAt)

                // TTL을 넘겨 지속된 스트림이 끝나기 전에 같은 유저가 새로 획득한 상황.
                val afterExpiry = now.plusSeconds(301)
                chat.acquireLock(userId, afterExpiry, 300)
                chat.releaseLockBy(userId, staleGeneration) shouldBe false

                chat.lockedByUserId shouldBe userId
                chat.isLockedAt(afterExpiry) shouldBe true
            }

            it("보유자가 다르면 건드리지 않는다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                chat.releaseLockBy(otherUserId, requireNotNull(chat.lockExpiresAt)) shouldBe false

                chat.lockedByUserId shouldBe userId
            }
        }

        describe("isLockedAt은") {
            it("잠금 보유자가 있고 만료 전이면 true다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                chat.isLockedAt(now.plusSeconds(299)) shouldBe true
            }

            it("만료 시각이 지나면 false다") {
                val chat = NoteSharedChat.create(noteId, workspaceId)
                chat.acquireLock(userId, now, 300)

                chat.isLockedAt(now.plusSeconds(300)) shouldBe false
            }
        }

        describe("NoteSharedChatMessage 생성은") {
            it("USER 역할은 authorUserId가 필수다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.create("0HZX2K7M9Q4AD", NoteSharedChatMessageRole.USER, null, "안녕")
                }
            }

            it("USER 역할은 authorUserId를 저장한다") {
                val message =
                    NoteSharedChatMessage.create("0HZX2K7M9Q4AD", NoteSharedChatMessageRole.USER, userId, "안녕")
                message.role shouldBe NoteSharedChatMessageRole.USER
                message.authorUserId shouldBe userId
            }

            it("ASSISTANT 역할은 authorUserId 없이 생성된다") {
                val message =
                    NoteSharedChatMessage.create("0HZX2K7M9Q4AD", NoteSharedChatMessageRole.ASSISTANT, null, "안녕")
                message.role shouldBe NoteSharedChatMessageRole.ASSISTANT
                message.authorUserId shouldBe null
            }

            it("USER/ASSISTANT 역할은 tool* 필드 없이 생성된다") {
                val message =
                    NoteSharedChatMessage.create("0HZX2K7M9Q4AD", NoteSharedChatMessageRole.USER, userId, "안녕")
                message.toolName shouldBe null
                message.toolDecision shouldBe null
                message.toolStatus shouldBe null
                message.toolUrl shouldBe null
            }
        }

        describe("NoteSharedChatMessage.createTool은") {
            it("TOOL 역할과 tool* 필드를 담고 authorUserId는 null이다") {
                val message =
                    NoteSharedChatMessage.createTool(
                        "0HZX2K7M9Q4AD",
                        "승인되었습니다",
                        "send_email",
                        "APPROVED",
                        "SUCCESS",
                        "https://example.com/result",
                    )

                message.role shouldBe NoteSharedChatMessageRole.TOOL
                message.authorUserId shouldBe null
                message.toolName shouldBe "send_email"
                message.toolDecision shouldBe "APPROVED"
                message.toolStatus shouldBe "SUCCESS"
                message.toolUrl shouldBe "https://example.com/result"
            }

            it("toolName이 비어 있으면 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    NoteSharedChatMessage.createTool("0HZX2K7M9Q4AD", "내용", "  ", null, null, null)
                }
            }
        }
    })
