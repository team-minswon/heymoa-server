package com.heymoa.agentchat.domain

/**
 * 승인 카드가 사람에게 보여 주는 내용입니다. ai 가 `tool_approval_request.card` 로 보내고 서버는 해석하지 않습니다 —
 * 모양만 확인해 승인 행에 굳히고, 새로고침한 화면이 같은 카드를 그리도록 그대로 돌려줍니다. 모든 값이 사람이 읽는 글자입니다.
 */
data class ApprovalCard(
    val title: String,
    /** 무엇에 하는가를 말하는 한 줄. */
    val target: String? = null,
    val warning: String? = null,
    val fields: List<Field>,
    val body: Body? = null,
    /** 여러 대상을 한 번에 승인할 때 대상마다 한 묶음. */
    val items: List<Item>? = null,
) {
    /**
     * 한 줄. 바뀌는 값이면 [before]·[after] 를, 아니면 [value] 를 듭니다. 목록이 바뀌면 [added]·[removed]·[kept] 로 나눠 듭니다.
     */
    data class Field(
        val label: String,
        val value: String? = null,
        val before: String? = null,
        val after: String? = null,
        val added: List<String>? = null,
        val removed: List<String>? = null,
        val kept: List<String>? = null,
    )

    data class Item(val title: String, val target: String? = null, val fields: List<Field>)

    data class Body(val label: String, val text: String)
}
