package com.wangzan101.ultronpro.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.ui.theme.LogoImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ULTRON-PRO logo: icon art inside rounded squares. Fillets are set to 0.28 of the side length by default (about 10 for 36dp, about 22 for 76dp). Once the user changes the logo, they draw the user's image. */
@Composable
fun UltronProLogo(size: Dp, modifier: Modifier = Modifier, corner: Dp = size * 0.28f, shape: Shape = RoundedCornerShape(corner)) {
    Image(
        rememberUltronProLogoPainter(), contentDescription = null,
        modifier.size(size).clip(shape),
        contentScale = ContentScale.Crop,
    )
}

/** The current logo: if the user has changed it in the settings, it will be the same image; otherwise, it is the original logo. When switching or restoring defaults, the changes will follow immediately. About pages, don't use it; always use the original logo. */
@Composable
fun rememberUltronProLogoPainter(): Painter {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val version by remember(flags) { flags.logoVersionChanges() }.collectAsState(flags.logoVersion())
    val image by produceState(LogoImage.cachedFor(version), version) {
        value = withContext(Dispatchers.IO) { LogoImage.load(context, version) }
    }
    val fallback = painterResource(R.drawable.ultronpro_launcher_art)
    val custom = image ?: return fallback
    return remember(custom) { BitmapPainter(custom) }
}

/**
 * Super-ellipse (|x|^5 + |y|^5 = 1): Curvature continuously varies, angles are fuller and edges are more prominent than regular rounded corners, and it shares the same language as the system icon.
 * Use it for the logo on the sidebar header; Users crop their own images into this shape.
 */
object SquircleShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        val rx = size.width / 2
        val ry = size.height / 2
        val steps = 96
        for (i in 0 until steps) {
            val t = 2 * Math.PI * i / steps
            val c = cos(t)
            val s = sin(t)
            val x = rx + rx * sign(c) * abs(c).pow(2.0 / 5)
            val y = ry + ry * sign(s) * abs(s).pow(2.0 / 5)
            if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
        }
        path.close()
        return Outline.Generic(path)
    }
}
