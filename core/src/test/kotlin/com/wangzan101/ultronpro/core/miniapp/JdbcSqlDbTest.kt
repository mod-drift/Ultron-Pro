package com.wangzan101.ultronpro.core.miniapp

import java.io.File

/** Library implementation running [SqlDbContract] on the JVM. */
class JdbcSqlDbTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcOpener.open(file, readOnly)
}
