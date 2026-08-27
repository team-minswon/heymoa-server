package com.heymoa.agentchat.domain

/**
 * 스코프 한 조각. **요청(무엇을 볼까)과 응답(무엇을 봤나) 양쪽이 같은 모양을 쓴다.**
 *
 * - `scope`(USER 행): `kind`·`id`만 채워진다
 * - `refs`(ASSISTANT 행): **저장할 때는 `kind`·`id`만이다.** 조회할 때
 *   `ScopeRefResolver` 가 지금 제목으로 무조건 덮으므로, 굳혀 둔 제목은 아무도 안 읽는
 *   죽은 값이고 그 사이 이름이 바뀌면 raw 행만 옛 제목을 든다
 *
 * **`V30` §5 의 주석은 이 판단 이전 것이다.** Flyway 체크섬 때문에 못 고치니 여기가 정본이다.
 *
 * **번호 각주용 필드(marker·quote·speaker·startMs)를 미리 두지 않는다.** 한때 넷을 비워 둔 채
 * 들고 있었는데, 그 단계는 다른 문턱 둘이 **함께** 통과해야 열리고
 * 둘 다 아직 없다. 열릴 때 optional 필드를 더하는 것은 어차피 덧붙이는 변경이라
 * 미리 파 두어 얻는 것이 없다 — 비어 있는 필드가 「인용까지 준비됐다」로 읽히는 손해만 있다.
 */
data class ScopeRef(val kind: ScopeRefKind, val id: String, val title: String? = null)

enum class ScopeRefKind {
    NOTE,
    PROJECT,
}
