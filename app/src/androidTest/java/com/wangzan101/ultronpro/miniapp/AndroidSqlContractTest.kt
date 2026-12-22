package com.wangzan101.ultronpro.miniapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.core.miniapp.SqlDb
import com.wangzan101.ultronpro.core.miniapp.SqlDbContract
import org.junit.runner.RunWith
import java.io.File

/** The library contract is on the real machine’s system SQLite ([AndroidSqlOpener]): it runs the same copy as JdbcSqlDb on the JVM. */
@RunWith(AndroidJUnit4::class)
class AndroidSqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = AndroidSqlOpener.open(file, readOnly)
}
