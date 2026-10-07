package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage.Reason

/**
 * 이 인스턴스가 허락한 노트 토픽 구독. 모든 변경은 [lock] 하나 아래에서 한다.
 *
 * 노트별 구독자 수를 훑는 것은 O(n) 이다. 인스턴스당 구독이 수천 건이 되면 noteId 별 맵으로 바꾼다.
 */
internal class NoteSubscriptionRegistry(private val maxSubscribersPerNote: Int) {
    private val lock = Any()
    private val subscriptions = mutableMapOf<Key, Subscription>()

    /** 등록했으면 null, 못 했으면 그 사유. */
    fun register(subscription: Subscription): Reason? = synchronized(lock) {
        when {
            subscriptions.containsKey(subscription.key) -> Reason.ALREADY_SUBSCRIBED

            subscriptions.values.any {
                it.noteId == subscription.noteId &&
                    it.key.sessionId == subscription.key.sessionId
            } ->
                Reason.ALREADY_SUBSCRIBED

            subscriptions.values.count { it.noteId == subscription.noteId } >= maxSubscribersPerNote ->
                Reason.TOO_MANY_SUBSCRIBERS

            else -> {
                subscriptions[subscription.key] = subscription
                null
            }
        }
    }

    fun size(): Int = synchronized(lock) { subscriptions.size }

    fun snapshot(): List<Subscription> = synchronized(lock) { subscriptions.values.toList() }

    fun remove(sessionId: String?, subscriptionId: String?) {
        if (sessionId == null || subscriptionId == null) return
        synchronized(lock) { subscriptions.remove(Key(sessionId, subscriptionId)) }
    }

    fun removeSession(sessionId: String?) {
        if (sessionId == null) return
        synchronized(lock) { subscriptions.keys.removeAll { it.sessionId == sessionId } }
    }

    /**
     * [subscription] 이 아직 그 자리에 있을 때만 [unsubscribe] 를 부르고, 성공하면 지운다.
     *
     * 보내기와 지우기가 같은 잠금 안이어야 한다. 사이에 같은 키로 다시 들어온 구독을 지우면
     * 상한 자리가 두 번 풀린다.
     */
    fun removeIfCurrent(subscription: Subscription, unsubscribe: () -> Boolean): Boolean = synchronized(lock) {
        if (subscriptions[subscription.key] !== subscription) return@synchronized false
        unsubscribe() && subscriptions.remove(subscription.key, subscription)
    }

    data class Key(val sessionId: String, val subscriptionId: String)

    /** 같은 키로 다시 들어온 구독과 구별해야 해서 동일성으로 비교한다. data class 가 아니다. */
    class Subscription(val key: Key, val userId: String, val noteId: String)
}
