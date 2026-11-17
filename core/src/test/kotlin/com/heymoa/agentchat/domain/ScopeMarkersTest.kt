package com.heymoa.agentchat.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class ScopeMarkersTest :
    DescribeSpec({
        describe("strip") {
            it("노트·프로젝트 마커를 통째로 뺀다") {
                ScopeMarkers.strip("@[9월 킥오프](noteId:0HZX2K7M9Q4AF)에서 @[출시](projectId:0HZX2K7M9Q4AE) 얘기") shouldBe
                    " 에서   얘기"
            }

            it("마커가 없으면 그대로 둔다") {
                ScopeMarkers.strip("이번 분기 목표가 뭐였지") shouldBe "이번 분기 목표가 뭐였지"
            }

            it("깨진 마커는 건드리지 않는다") {
                ScopeMarkers.strip("@[제목만 있고 괄호가 없다") shouldBe "@[제목만 있고 괄호가 없다"
                ScopeMarkers.strip("@[제목](noteId:짧다)") shouldBe "@[제목](noteId:짧다)"
            }

            it("이스케이프한 대괄호가 든 마커도 뺀다") {
                ScopeMarkers.strip("""@[대괄호 \] 있는 제목](noteId:0HZX2K7M9Q4AF) 요약""") shouldBe "  요약"
            }
        }
    })
