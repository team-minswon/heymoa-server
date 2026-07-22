package com.heymoa.integration.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class ToolConnectionTest :
    DescribeSpec({
        val workspaceId = "0HZX2K7M9Q4AA"
        val userId = "0HZX2K7M9Q4AB"

        describe("ToolConnection을 생성하면") {
            it("토큰과 함께 생성된다") {
                val connection = ToolConnection.create(
                    workspaceId = workspaceId,
                    provider = ToolProvider.LINEAR,
                    connectedByUserId = userId,
                    encryptedAccessToken = "enc-access",
                    encryptedRefreshToken = "enc-refresh",
                    accessTokenExpiresAt = Instant.parse("2026-07-22T00:00:00Z"),
                    scope = "read write",
                )

                connection.workspaceId shouldBe workspaceId
                connection.connectedByUserId shouldBe userId
                connection.provider shouldBe ToolProvider.LINEAR
                connection.encryptedAccessToken shouldBe "enc-access"
                connection.encryptedRefreshToken shouldBe "enc-refresh"
                connection.scope shouldBe "read write"
            }

            it("열세 자리가 아닌 워크스페이스 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolConnection.create("short", ToolProvider.GITHUB, userId, "a", null, null, null)
                }
            }

            it("열세 자리가 아닌 유저 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolConnection.create(workspaceId, ToolProvider.GITHUB, "short", "a", null, null, null)
                }
            }

            it("빈 access token을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    ToolConnection.create(workspaceId, ToolProvider.GITHUB, userId, "", null, null, null)
                }
            }
        }

        describe("reconnect를 호출하면") {
            it("다른 ADMIN이 재연동하면 connectedBy가 바뀐다") {
                val connection = ToolConnection.create(workspaceId, ToolProvider.LINEAR, userId, "a", null, null, null)

                connection.reconnect("0HZX2K7M9Q4AC", "b", null, null, null)

                connection.connectedByUserId shouldBe "0HZX2K7M9Q4AC"
                connection.encryptedAccessToken shouldBe "b"
            }
        }

        describe("updateTokens를 호출하면") {
            it("토큰과 만료 시각을 갱신한다") {
                val connection = ToolConnection.create(
                    workspaceId,
                    ToolProvider.GITHUB,
                    userId,
                    "old",
                    "old-r",
                    null,
                    null,
                )

                connection.updateTokens("new", "new-r", Instant.parse("2026-08-01T00:00:00Z"), "repo")

                connection.encryptedAccessToken shouldBe "new"
                connection.encryptedRefreshToken shouldBe "new-r"
                connection.accessTokenExpiresAt shouldBe Instant.parse("2026-08-01T00:00:00Z")
                connection.scope shouldBe "repo"
            }
        }

        describe("isAccessTokenExpired는") {
            val now = Instant.parse("2026-07-22T12:00:00Z")

            it("만료 시각이 없으면 만료로 보지 않는다") {
                val connection = ToolConnection.create(workspaceId, ToolProvider.LINEAR, userId, "a", null, null, null)

                connection.isAccessTokenExpired(now, leewaySeconds = 60) shouldBe false
            }

            it("만료까지 leeway보다 여유가 있으면 만료가 아니다") {
                val connection = ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    "a",
                    null,
                    now.plusSeconds(300),
                    null,
                )

                connection.isAccessTokenExpired(now, leewaySeconds = 60) shouldBe false
            }

            it("만료까지 leeway 이내로 임박하면 만료로 본다") {
                val connection = ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    "a",
                    null,
                    now.plusSeconds(30),
                    null,
                )

                connection.isAccessTokenExpired(now, leewaySeconds = 60) shouldBe true
            }
        }
    })
