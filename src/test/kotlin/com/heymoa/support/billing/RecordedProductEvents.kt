package com.heymoa.support.billing

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventPort
import java.util.concurrent.ConcurrentLinkedQueue

class RecordedProductEvents : ProductEventPort {
    val events = ConcurrentLinkedQueue<ProductEvent>()

    override fun capture(event: ProductEvent) {
        events += event
    }

    fun clear() = events.clear()
}
