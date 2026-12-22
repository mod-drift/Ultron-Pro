package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxPathContract
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxPort
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The path rules of AndroidSandbox are run on the JVM: the directory is changed to a temporary directory, and the process cannot be started. */
class AndroidSandboxContractTest : SandboxPathContract() {
    private val tmp: File = Files.createTempDirectory("android-sandbox").toFile()
    private fun dirs() = SandboxDirs(File(tmp, "files/sandbox"), File(tmp, "cache/proot-tmp"), File(tmp, "lib"), JVM_GATE, SandboxTree())
    override fun sandbox(): SandboxPort = AndroidSandbox(dirs(), { SandboxStatus.Ready(false) }, { emptyList() })
    override fun outsideDir(): File = File(tmp, "outside").apply { mkdirs() }

    // Read files, search files, check upload paths without holding a tree-writing license: if they build the workspace directory by hand, reset the last rmdir to half the time it's KK1KT
    @Test fun lookingUpPathsNeverCreatesTheWorkspace() {
        val sb = AndroidSandbox(dirs(), { SandboxStatus.Ready(false) }, { emptyList() })
        assertNotNull(sb.hostRoot("fresh", "/workspace/a.txt", forWrite = false))
        sb.uploadCheck("fresh", "/workspace/a.txt")
        assertFalse(dirs().workspace(WorkspaceKey.Conversation("fresh")).exists())
        assertFalse(dirs().work.exists())
    }
}
