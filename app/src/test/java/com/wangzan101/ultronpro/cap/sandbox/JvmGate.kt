package com.wangzan101.ultronpro.cap.sandbox

import com.wangzan101.ultronpro.core.workspace.NioFdSys
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate

/** The gate in the JVM test (approximation by path; on mobile phones it is AndroidFdSys.gate). */
internal val JVM_GATE = WorkspaceFileGate(NioFdSys)
