package com.realillust.support.postgres

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.beans.factory.getBean
import org.springframework.test.context.junit.jupiter.SpringExtension

class PostgresDataCleanupExtension : BeforeEachCallback {

    override fun beforeEach(context: ExtensionContext) {
        val cleaner = SpringExtension.getApplicationContext(context)
            .getBean<PostgresDataCleaner>()
        cleaner.clear()
    }
}
