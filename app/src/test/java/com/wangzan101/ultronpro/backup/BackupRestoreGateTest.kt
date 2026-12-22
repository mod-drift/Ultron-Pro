package com.wangzan101.ultronpro.backup

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The recovery mark in the process: it is empty before the import is successful, and remains after the import is successful (until the end of the process).
 * In one test, it is asserted sequentially: the mark is process-level, and other tests will be changed to it if they are run first.
 */
class BackupRestoreGateTest {
    private val manifest = BackupManifest(appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0, entries = emptyList())

    @Test fun marksTheRestoredBackupFromTheMomentAnImportSucceeds() {
        assertNull(BackupRestoreGate.restored.value)
        BackupRestoreGate.markRestored(manifest)
        assertSame(manifest, BackupRestoreGate.restored.value)
    }
}
