package com.heymoa.agentdelegation.presentation.oauth

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentOAuthClientRulesTest :
    DescribeSpec({
        val allowed = setOf("claude.ai", "chatgpt.com")

        describe("등록할 수 있는 돌아갈 주소는") {
            it("loopback 의 http 는 포트·경로와 상관없이 받는다") {
                listOf(
                    "http://127.0.0.1:53682/callback/abc",
                    "http://localhost:3118/callback",
                    "http://[::1]/cb",
                    "http://LOCALHOST/callback",
                ).forEach { AgentOAuthClientRules.isRegistrable(it, allowed) shouldBe true }
            }

            it("https 는 허용 호스트와 정확히 같을 때만 받는다") {
                AgentOAuthClientRules.isRegistrable("https://claude.ai/api/mcp/auth_callback", allowed) shouldBe true
                AgentOAuthClientRules.isRegistrable("https://chatgpt.com/connector/oauth/x", allowed) shouldBe true
                AgentOAuthClientRules.isRegistrable("https://evil.claude.ai/cb", allowed) shouldBe false
                AgentOAuthClientRules.isRegistrable("https://claude.ai.evil.example/cb", allowed) shouldBe false
            }

            it("원격 http·위험한 scheme·사용자 정보가 든 주소·fragment 는 거절한다") {
                listOf(
                    "http://claude.ai/cb",
                    "http://evil.example/cb",
                    "javascript:alert(1)",
                    "data:text/html,x",
                    "https://claude.ai@evil.example/cb",
                    "http://127.0.0.1/cb#frag",
                    "not a uri",
                    // SAS JDBC 저장소가 쉼표로 나눠 읽어, 저장 뒤 https://evil.example 이 따로 등록됩니다
                    "http://127.0.0.1/cb,https://evil.example/callback",
                ).forEach { AgentOAuthClientRules.isRegistrable(it, allowed) shouldBe false }
            }
        }

        describe("인가 요청의 돌아갈 주소는") {
            it("loopback 이면 포트만 달라도 등록한 주소와 같다고 본다") {
                AgentOAuthClientRules.matchesRegistered(
                    "http://localhost:5000/callback",
                    setOf("http://localhost:3118/callback"),
                ) shouldBe true
                AgentOAuthClientRules.matchesRegistered(
                    "http://127.0.0.1:61111/callback",
                    setOf("http://127.0.0.1/callback"),
                ) shouldBe true
            }

            it("경로·호스트가 다르거나 loopback 이 아니면 같지 않다") {
                AgentOAuthClientRules.matchesRegistered(
                    "http://localhost:5000/other",
                    setOf("http://localhost:3118/callback"),
                ) shouldBe false
                AgentOAuthClientRules.matchesRegistered(
                    "http://127.0.0.1:5000/callback",
                    setOf("http://localhost:3118/callback"),
                ) shouldBe false
                AgentOAuthClientRules.matchesRegistered(
                    "https://claude.ai:8443/cb",
                    setOf("https://claude.ai/cb"),
                ) shouldBe false
            }
        }

        describe("저장 열 길이는") {
            it("이름 200자·쉼표로 이은 주소 1,000자까지 받는다") {
                AgentOAuthClientRules.fitsStorage("a".repeat(200), listOf("http://127.0.0.1/cb")) shouldBe true
                AgentOAuthClientRules.fitsStorage("a".repeat(201), listOf("http://127.0.0.1/cb")) shouldBe false
                AgentOAuthClientRules.fitsStorage(null, List(60) { "http://127.0.0.1/callback/$it" }) shouldBe false
            }
        }

        describe("등록 scope 와 grant type 은") {
            it("mcp:read·mcp:write 와 인가 코드·갱신만 받는다") {
                val allowed = setOf("mcp:read", "mcp:write")
                AgentOAuthClientRules.isRegistrableScope(emptyList(), allowed) shouldBe true
                AgentOAuthClientRules.isRegistrableScope(listOf("mcp:read"), allowed) shouldBe true
                AgentOAuthClientRules.isRegistrableScope(listOf("mcp:read", "mcp:write"), allowed) shouldBe true
                AgentOAuthClientRules.isRegistrableScope(listOf("mcp:read", "openid"), allowed) shouldBe false
                AgentOAuthClientRules.isRegistrableGrantTypes(listOf("authorization_code", "refresh_token")) shouldBe
                    true
                AgentOAuthClientRules.isRegistrableGrantTypes(listOf("client_credentials")) shouldBe false
                AgentOAuthClientRules.isRegistrableAuthMethod("none") shouldBe true
                AgentOAuthClientRules.isRegistrableAuthMethod(null) shouldBe true
                AgentOAuthClientRules.isRegistrableAuthMethod("private_key_jwt") shouldBe false
            }
        }
    })
