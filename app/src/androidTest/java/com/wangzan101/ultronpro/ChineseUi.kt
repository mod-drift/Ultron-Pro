package com.wangzan101.ultronpro

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.i18n.AppLanguage
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * The real-time test fixed the interface for ULTRON-PRO to the Chinese (assets written in Chinese): "Atre 13" is temporarily replaced by "Application language" for the system and is replaced by "Credit Chinese" for the test
 * It should be placed in the outermost layer (`@get:Rule(order = Int.MIN_VALUE)`), and changed before the interface comes up.
 * There is no single App language for Android 12 and before. The test interface follows the system: please run on the Simplified Chinese system.
 */
class ChineseUi : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return base.evaluate()
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val simplified = { context.resources.getString(R.string.ui_locale) == AppLanguage.SimplifiedChinese.tag }
            if (simplified()) return base.evaluate()
            val lm = context.getSystemService(LocaleManager::class.java)
            val before = lm.applicationLocales
            lm.applicationLocales = LocaleList.forLanguageTags(AppLanguage.SimplifiedChinese.tag)
            waitFor(simplified)
            try {
                base.evaluate()
            } finally {
                lm.applicationLocales = before
            }
        }
    }

    private fun waitFor(ok: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5_000
        while (!ok() && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
    }
}
