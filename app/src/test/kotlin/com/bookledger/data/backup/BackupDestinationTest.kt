package com.bookledger.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BackupDestinationTest {

    @Test
    fun serverConfiguredUserSeesServerLocalCloudOrder() {
        val destinations = BackupDestination.availableFor(isServerConfigured = true)
        assertEquals(
            listOf(
                BackupDestination.SERVER,
                BackupDestination.LOCAL,
                BackupDestination.CLOUD
            ),
            destinations
        )
    }

    @Test
    fun localOnlyUserSeesLocalCloudOrder() {
        val destinations = BackupDestination.availableFor(isServerConfigured = false)
        assertEquals(
            listOf(
                BackupDestination.LOCAL,
                BackupDestination.CLOUD
            ),
            destinations
        )
    }

    @Test
    fun defaultBackupFilenameUsesExpectedFormat() {
        val fixed = Instant.parse("2026-12-27T02:55:14Z")
        val filename = BackupDestination.defaultBackupFilename(now = fixed, zoneId = ZoneOffset.UTC)
        assertEquals("bookledger_backup_20261227_025514.blbak", filename)
        assertTrue(filename.endsWith(".blbak"))
    }
}
