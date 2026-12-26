package com.htmake.reader.api

import com.htmake.reader.config.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.scheduling.annotation.Scheduled

class ScheduledJobConfigTest {

    @Test
    fun `scheduled job cron defaults remain overridable without changing production timing`() {
        val shelfDefault = "0 0/10 * * * ?"
        val backupDefault = "0 50 23 * * ?"

        assertEquals("\${reader.app.shelfUpdateCron:$shelfDefault}", cronOf("shelfUpdateJob"))
        assertEquals("\${reader.app.remoteBookSourceUpdateCron:$shelfDefault}", cronOf("remoteBookSourceSubUpdateJob"))
        assertEquals("\${reader.app.autoBackupCron:$backupDefault}", cronOf("autoBackup"))

        val config = AppConfig()
        assertEquals(shelfDefault, config.shelfUpdateCron)
        assertEquals(shelfDefault, config.remoteBookSourceUpdateCron)
        assertEquals(backupDefault, config.autoBackupCron)
    }

    private fun cronOf(methodName: String): String =
        YueduApi::class.java.getDeclaredMethod(methodName)
            .getAnnotation(Scheduled::class.java)
            .cron
}
