package com.realillust.support.mysql

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.beans.factory.getBean
import org.springframework.test.context.junit.jupiter.SpringExtension

class MySQLDataCleanupExtension : BeforeEachCallback {

    override fun beforeEach(context: ExtensionContext) {
        val cleaner = SpringExtension.getApplicationContext(context)
            .getBean<MySQLDataCleaner>()
        cleaner.clear()
    }
}
