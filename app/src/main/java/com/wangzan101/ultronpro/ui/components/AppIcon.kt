package com.wangzan101.ultronpro.ui.components

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** The own icon of an App on the phone (shared by the list of selected Apps); read in the background, leaving a light gray placeholder before reading it out. What has been read in the same process will no longer be read. */
@Composable
fun AppIcon(pkg: String, size: Dp = 30.dp) {
    val pm = LocalContext.current.packageManager
    val px = with(LocalDensity.current) { size.roundToPx() }
    // Reset the entire block by package name when the same location is replaced by a different App (list reorder, search filter): produceState for key will keep a chart of App and cannot be followed
    key(pkg, px) {
        val bitmap by produceState(AppIcons.cached(pkg, px)) {
            if (value == null) value = withContext(Dispatchers.IO) { AppIcons.load(pm, pkg, px) }
        }
        val b = bitmap
        if (b != null) Image(b, null, Modifier.size(size))
        else Box(Modifier.size(size).background(UltronProTheme.colors.fill, RoundedCornerShape(size * 0.27f)))
    }
}

private object AppIcons {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun cached(pkg: String, px: Int): ImageBitmap? = cache["$pkg@$px"]

    fun load(pm: PackageManager, pkg: String, px: Int): ImageBitmap? = cache["$pkg@$px"] ?: runCatching {
        val d = pm.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(bmp))
        bmp.asImageBitmap()
    }.getOrNull()?.also { cache["$pkg@$px"] = it }
}
