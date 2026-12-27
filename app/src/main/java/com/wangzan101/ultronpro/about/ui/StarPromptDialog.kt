package com.wangzan101.ultronpro.about.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.ui.components.pressScale
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import com.wangzan101.ultronpro.ui.theme.UltronProSize
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType

/** "Star Request" pop-up: pops up the first time you open the upgrade to describe what ULTRON-PRO can do and invites users to click Star on GitHub. */
@Composable
internal fun StarPromptDialog(
    onGoGitHub: () -> Unit,
    onStarred: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = UltronProTheme.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = UltronProShapes.Sheet,
            color = c.surface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        ) {
            Column(
                Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Original logo: This is the brand moment, not an image that has been exchanged with the user (consistent with the About page)
                Image(
                    painterResource(R.drawable.ultronpro_launcher_art), contentDescription = null,
                    Modifier.size(60.dp).clip(RoundedCornerShape(17.dp)),
                )
                Text(stringResource(R.string.star_title), Modifier.padding(top = 16.dp), style = UltronProType.Title, color = c.ink)
                Text(
                    stringResource(R.string.star_subtitle), Modifier.padding(top = 6.dp),
                    style = UltronProType.Caption, color = c.ink2, textAlign = TextAlign.Center,
                )
                FeatureCard()
                Text(
                    stringResource(R.string.star_ask), Modifier.padding(top = 16.dp),
                    style = UltronProType.Caption, color = c.ink2, textAlign = TextAlign.Center,
                )
                GithubStarButton(stringResource(R.string.star_go_github), onGoGitHub, Modifier.padding(top = 18.dp))
                UltronProButton(
                    stringResource(R.string.star_done), onStarred,
                    Modifier.fillMaxWidth().padding(top = 10.dp), kind = ButtonKind.Tonal,
                )
                Text(
                    stringResource(R.string.star_later),
                    Modifier.fillMaxWidth().padding(top = 12.dp).clip(UltronProShapes.Tile).clickable(onClick = onDismiss).padding(vertical = 10.dp),
                    style = UltronProType.Caption, color = c.ink3, textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Main button: Go to GitHub. After opening the webpage, the pop-up window won't close; wait for the user to return and click "Already clicked Star" or "We'll talk later." */
@Composable
private fun GithubStarButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = UltronProTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxWidth().height(UltronProSize.Button)
            .pressScale(interactionSource = interactionSource)
            .background(c.ink, UltronProShapes.Button)
            .clip(UltronProShapes.Button)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(UltronProIcons.GitHub, contentDescription = null, Modifier.size(18.dp), tint = c.surface)
            Text(text, style = UltronProType.BodyStrong, color = c.surface)
        }
    }
}

/** Ability Card: Introduced in a single sentence, with 6 ability icons below. */
@Composable
private fun FeatureCard() {
    val c = UltronProTheme.colors
    val features = listOf(
        UltronProIcons.TouchControl to R.string.star_feat_app,
        UltronProIcons.Globe to R.string.star_feat_web,
        UltronProIcons.Terminal to R.string.star_feat_code,
        UltronProIcons.Photo to R.string.star_feat_media,
        UltronProIcons.Handset to R.string.star_feat_call,
        UltronProIcons.Data to R.string.star_feat_data,
    )
    Column(
        Modifier.padding(top = 18.dp).fillMaxWidth().background(c.fill, UltronProShapes.Card)
            .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.star_head), style = UltronProType.Caption.copy(fontWeight = FontWeight.SemiBold), color = c.ink)
        features.chunked(3).forEachIndexed { i, rowItems ->
            Row(Modifier.fillMaxWidth().padding(top = if (i == 0) 14.dp else 16.dp)) {
                rowItems.forEach { (icon, labelRes) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, contentDescription = null, Modifier.size(UltronProSize.Icon), tint = c.ink)
                        Text(stringResource(labelRes), Modifier.padding(top = 8.dp), style = UltronProType.Hint, color = c.ink2)
                    }
                }
            }
        }
    }
}
