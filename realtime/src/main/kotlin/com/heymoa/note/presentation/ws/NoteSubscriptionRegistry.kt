package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage.Reason

internal class NoteSubscriptionRegistry(private val maxSubscribersPerNote: Int) {
    private val lock = Any()
    private val subscriptions = mutableMapOf<Key, Subscription>()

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

    fun removeIfCurrent(subscription: Subscription, unsubscribe: () -> Boolean): Boolean = synchronized(lock) {
        if (subscriptions[subscription.key] !== subscription) return@synchronized false
        unsubscribe() && subscriptions.remove(subscription.key, subscription)
    }

    data class Key(val sessionId: String, val subscriptionId: String)

    class Subscription(val key: Key, val userId: String, val noteId: String)
}
