package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import android.app.Activity
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.ui.components.cardSurface
import com.wangzan101.ultronpro.ui.components.PermissionDenial
import com.wangzan101.ultronpro.ui.components.appDetailsIntent
import com.wangzan101.ultronpro.ui.theme.UltronProColors
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import com.wangzan101.ultronpro.ui.theme.UltronProRadius
import com.wangzan101.ultronpro.ui.theme.UltronProShapes
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.core.miniapp.AppOrigin
import com.wangzan101.ultronpro.core.miniapp.MiniAppPackage
import com.wangzan101.ultronpro.miniapp.MiniAppImportActivity
import com.wangzan101.ultronpro.miniapp.MiniAppTransfer
import com.wangzan101.ultronpro.ui.components.ButtonKind
import com.wangzan101.ultronpro.ui.components.ButtonSize
import com.wangzan101.ultronpro.ui.components.UltronProButton
import com.wangzan101.ultronpro.settings.ui.models.refresh

/** The talk page attachment. */
object AttachCopy {
    val ADD: String get() = tr(R.string.attach_add)
    val CAMERA: String get() = tr(R.string.attach_camera)
    val ALBUM: String get() = tr(R.string.attach_album)
    val FILES: String get() = tr(R.string.attach_files)
    val RECENT: String get() = tr(R.string.attach_recent)
    val RECENT_PARTIAL: String get() = tr(R.string.attach_recent_partial)
    val ALL: String get() = tr(R.string.attach_all)
    val MORE: String get() = tr(R.string.attach_more)
    val CHANGE: String get() = tr(R.string.attach_change)
    val NO_PHOTOS: String get() = tr(R.string.attach_no_photos)
    val NEED_ACCESS: String get() = tr(R.string.attach_need_access)
    val GRANT: String get() = tr(R.string.attach_grant)
    val GRANT_HINT: String get() = tr(R.string.attach_grant_hint)
    val FULL: String get() = tr(R.string.attach_full, AttachTray.LIMIT)
    val NO_CAMERA: String get() = tr(R.string.attach_no_camera)
    val CAMERA_DENIED: String get() = tr(R.string.attach_camera_denied)
    val GONE: String get() = tr(R.string.attach_gone)
    val IMPORTING: String get() = tr(R.string.attach_importing)

    fun remove(name: String) = tr(R.string.attach_remove, name)
    fun overLimit(n: Int) = tr(R.string.attach_over_limit, AttachTray.LIMIT, n)
}

// ---------- + requires system interface activities ----------

/**
 * The "+" panel requires the system interface or photos: camera, album, file, photo permissions (asked once when opening for the first time) and recent photos.
 * The selected and photographed results are handed over to [onPicked]; click on the latest photo and handed over to [onToggle], and when it is full (return false) [onFull].
 */
internal class AttachLaunchers(
    val camera: () -> Unit,
    val album: () -> Unit,
    val files: () -> Unit,
    val deviceFiles: (() -> Unit)?,
    val access: PhotoAccess,
    val recent: List<PendingAttachment>?,
    val grant: () -> Unit,
    val toggle: (PendingAttachment) -> Unit,
)

/** Mark of camera permission being denied: This is used to determine whether the system will stop popping up the box when clicking "Photography". */
private val CameraDenial = PermissionDenial("attach", "camera_denied", Manifest.permission.CAMERA)

@Composable
internal fun rememberAttachLaunchers(
    onPicked: (List<String>) -> Unit,
    onToggle: (PendingAttachment) -> Boolean,
    onFull: () -> Unit,
    onDeviceFiles: (() -> Unit)? = null,
): AttachLaunchers {
    val context = LocalContext.current
    var access by remember { mutableStateOf(RecentPhotos.access(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    val recent by produceState<List<PendingAttachment>?>(null, access, refresh) {
        value = if (access == PhotoAccess.None) emptyList() else RecentPhotos.query(context)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = RecentPhotos.access(context)
        // Just record the rejection or not; whether the system will no longer pop up the box will be judged next time when you click "Allow access to photos" (see PermissionDenial)
        RecentPhotos.denial.record(context, denied = access == PhotoAccess.None)
        refresh++
    }
    // When you return to the App (you may have just changed the photo permissions in the system settings or just taken a photo), take another look; the panel was already reading when it was first opened.
    var resumedOnce by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        val now = RecentPhotos.access(context)
        if (now != access) access = now else if (resumedOnce) refresh++
        resumedOnce = true
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        if (access == PhotoAccess.None && !RecentPhotos.asked(context)) {
            RecentPhotos.markAsked(context)
            permissions.launch(RecentPhotos.permissions())
        }
    }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri ?: return@rememberLauncherForActivityResult
        cameraUri = null
        if (ok) onPicked(listOf(uri)) else AttachFiles.discardCamera(context, Uri.parse(uri))
    }
    // After declaring the CAMERA permission, the system camera requires the application to obtain authorization first; if there is no authorization, ACTION_IMAGE_CAPTURE will throw SecurityException
    fun startCamera() {
        val uri = AttachFiles.newCameraUri(context)
        cameraUri = uri.toString()
        try {
            camera.launch(uri)
        } catch (e: ActivityNotFoundException) {
            cameraUri = null
            AttachFiles.discardCamera(context, uri)
            Toast.makeText(context, AttachCopy.NO_CAMERA, Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            cameraUri = null
            AttachFiles.discardCamera(context, uri)
            Toast.makeText(context, AttachCopy.NO_CAMERA, Toast.LENGTH_SHORT).show()
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        CameraDenial.record(context, denied = !granted)
        // When rejecting, just say: At this time, it is still unclear whether you are rejecting, or pressing return to cancel the pop-up box, instead of throwing away the settings page on the spot;
        // The next time you click "Photo", the system no longer pops up the pop-up box before going to the App information page (see PermissionDenial)
        if (granted) startCamera() else Toast.makeText(context, AttachCopy.CAMERA_DENIED, Toast.LENGTH_SHORT).show()
    }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachTray.LIMIT)) { uris ->
        onPicked(uris.map { it.toString() })
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        onPicked(uris.map { it.toString() })
    }
    val openAlbum = { album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    return AttachLaunchers(
        camera = {
            when {
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> startCamera()
                // Rejected and the system no longer pops up the box: you can only open it in the App information
                CameraDenial.blocked(context) -> context.startActivity(appDetailsIntent(context))
                else -> cameraPermission.launch(Manifest.permission.CAMERA)
            }
        },
        album = openAlbum,
        files = { files.launch(arrayOf("*/*")) },
        deviceFiles = onDeviceFiles,
        access = access,
        recent = recent,
        grant = {
            RecentPhotos.markAsked(context)
            // Rejected and the system no longer pops up the box: you can only open it in the App information
            if (access == PhotoAccess.None && RecentPhotos.denial.blocked(context)) context.startActivity(appDetailsIntent(context))
            else permissions.launch(RecentPhotos.permissions())
        },
        toggle = { if (!onToggle(it)) onFull() },
    )
}

/**
 * The most recent photo: a square thumbnail; a blue frame, a light blue cover, and a serial number with a blue background in the upper right corner when selected, and an empty circle in the upper right corner when not selected.
 * Click to give it to [onClick] (select or cancel); give it to [onPreview] and press and hold to see the big picture, the selected status will not change.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecentCell(photo: PendingAttachment, order: Int?, onClick: () -> Unit, onPreview: (() -> Unit)? = null) {
    val c = UltronProTheme.colors
    val thumb = rememberAttachImage(AttachImage.Picked(photo.uri), RECENT_PX)
    val selectLabel = stringResource(if (order != null) R.string.attach_deselect else R.string.attach_select)
    val previewLabel = stringResource(R.string.attach_view_large)
    val press = if (onPreview == null) {
        Modifier.clickable(onClickLabel = selectLabel, onClick = onClick)
    } else {
        Modifier.combinedClickable(onClickLabel = selectLabel, onLongClickLabel = previewLabel, onLongClick = onPreview, onClick = onClick)
    }
    Box(
        Modifier.testTag("recent-photo").aspectRatio(1f).clip(CellShape).background(c.fill)
            .semantics { selected = order != null }
            .then(press),
    ) {
        thumb?.let { Image(it, photo.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        if (order != null) Box(Modifier.matchParentSize().background(c.accent.copy(alpha = 0.12f)).border(2.5.dp, c.accent, CellShape))
        Box(
            Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp)
                .background(if (order != null) c.accent else Color.Black.copy(alpha = 0.18f), CircleShape)
                .border(1.5.dp, if (order != null) c.accent else Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (order != null) Text("$order", style = BadgeText, color = c.onAccent)
        }
    }
}

/** Preview a photo that has not yet been sent: View the enlarged image on the app’s viewing page; a prompt will sound if it cannot be read. */
@Composable
internal fun rememberPhotoPreview(): (PendingAttachment) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) {
        { photo ->
            scope.launch {
                if (!AttachFiles.openPending(context, photo.uri, photo.name)) {
                    Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

// ---------- Ready to go ----------

/** There is a row of attachments waiting to be sent above the input box: photos are block thumbnails, files are small cards (type, name, size), click to preview or open, and remove the × in the upper right corner. */
@Composable
internal fun PendingTray(
    items: List<PendingAttachment>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpen: ((PendingAttachment) -> Unit)? = null,
) {
    val c = UltronProTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        modifier.fillMaxWidth().testTag("attach-tray").horizontalScroll(rememberScrollState()).padding(start = 4.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (a in items) {
            val conversationId = a.workspaceConversationId
            val path = a.workspacePath
            val workspaceImage = if (conversationId != null && path != null) AttachImage.Sent(conversationId, path) else null
            val openModifier = Modifier.clickable(
                role = if (a.photo) Role.Image else Role.Button,
                onClickLabel = stringResource(if (a.photo) R.string.attach_view_large else R.string.chat_open),
            ) {
                if (onOpen != null) {
                    onOpen(a)
                } else {
                    scope.launch {
                        val opened = if (workspaceImage != null) {
                            AttachFiles.openSent(context, workspaceImage.conversationId, workspaceImage.path)
                        } else {
                            AttachFiles.openPending(context, a.uri, a.name)
                        }
                        if (!opened) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            Box {
                if (a.photo) {
                    val thumb = rememberAttachImage(workspaceImage ?: AttachImage.Picked(a.uri), TRAY_PX)
                    Box(Modifier.testTag("tray-photo").size(58.dp).clip(ChipShape).background(c.fill).then(openModifier)) {
                        thumb?.let { Image(it, a.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                } else {
                    Row(
                        Modifier.testTag("tray-file").height(58.dp).widthIn(max = 200.dp).cardSurface(c, ChipShape)
                            .clip(ChipShape).then(openModifier).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TypeBadge(a.name, Modifier.size(28.dp, 34.dp), small = true)
                        Column(Modifier.widthIn(max = 130.dp)) {
                            Text(a.name, style = ChipName, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ChatViewModel.sizeLabel(a.size), style = ChipMeta, color = c.ink3, maxLines = 1)
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.TopEnd).offset(6.dp, (-6).dp).size(20.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable(role = Role.Button, onClickLabel = AttachCopy.remove(a.name)) { onRemove(a.uri) }
                        .semantics { contentDescription = AttachCopy.remove(a.name) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(UltronProIcons.Close, null, Modifier.size(12.dp), tint = Color.White)
                }
            }
        }
    }
}

// ---------- Sent ----------

/**
 * Attachments in user messages: photos arranged in a grid (see [PhotoGrid]; 1 photo to maintain proportion, 2 photos side by side, 3 photos in three columns), the file is a card (type, name, size);
 * Click on the photo or card and give it to [onOpen] (open in the view page in the app). The widest [maxWidth].
 */
@Composable
internal fun SentAttachments(parsed: AttachmentMessage.Parsed, conversationId: String?, maxWidth: Dp, onOpen: (AttachmentMessage.Item) -> Unit) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (parsed.photos.isNotEmpty()) SentPhotos(parsed.photos, conversationId, maxWidth, onOpen)
        for (f in parsed.files) {
            SentFileCard(f, maxWidth) { onOpen(f) }
            if (conversationId != null && f.name.endsWith(".ultronproapp", ignoreCase = true)) ImportMiniApp(conversationId, f)
        }
    }
}

/** "Import as small application" under the `.ultronproapp` attachment issued: Read the attachment (in the background) and hand it to the import page, which will be viewed first and then installed. */
@Composable
private fun ImportMiniApp(conversationId: String, f: AttachmentMessage.Item) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    UltronProButton(
        stringResource(R.string.miniapp_import_card),
        {
            busy = true
            scope.launch {
                val bytes = AttachFiles.readSent(context, conversationId, f.path, MiniAppPackage.MAX_BYTES)
                busy = false
                if (bytes == null) {
                    Toast.makeText(context, R.string.miniapp_import_card_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                MiniAppImportActivity.openHanded(context, MiniAppTransfer.handoff(bytes, AppOrigin.Imported))
            }
        },
        Modifier.testTag("sent-file-import-miniapp"),
        kind = ButtonKind.Secondary,
        size = ButtonSize.Small,
        enabled = !busy,
    )
}

/** The `/workspace/...` citation produced by the model in the answer: photos are arranged in a grid, documents are drawn on cards, and left aligned with the answer. */
@Composable
internal fun OutputRefs(answer: String, conversationId: String?, onOpen: (AttachmentMessage.Item) -> Unit) {
    val parsed = remember(answer) { outputRefsParsed(answer) }
    if (!parsed.hasAttachments) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (parsed.photos.isNotEmpty()) SentPhotos(parsed.photos, conversationId, OutputRefMaxWidth, onOpen)
        for (f in parsed.files) SentFileCard(f, OutputRefMaxWidth) { onOpen(f) }
    }
}

private val OutputRefMaxWidth = 320.dp

@Composable
private fun SentPhotos(photos: List<AttachmentMessage.Item>, conversationId: String?, maxWidth: Dp, onOpen: (AttachmentMessage.Item) -> Unit) {
    val c = UltronProTheme.colors
    val cols = PhotoGrid.columns(photos.size)
    if (cols == 1) {
        val p = photos.single()
        val thumb = conversationId?.let { rememberAttachImage(AttachImage.Sent(it, p.path), SINGLE_PX) }
        val ratio = thumb?.let { (it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(0.56f, 1.8f) } ?: 0.75f
        Box(
            Modifier.testTag("sent-photo").width(minOf(SingleWidth, maxWidth)).aspectRatio(ratio).clip(GridPhotoShape).background(c.fill)
                .clickable(role = Role.Image, onClickLabel = stringResource(R.string.attach_view_large)) { onOpen(p) },
        ) {
            thumb?.let { Image(it, p.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        }
        return
    }
    val gap = 4.dp
    val cell = minOf(if (cols == 2) 118.dp else 96.dp, (maxWidth - gap * (cols - 1)) / cols)
    val px = with(LocalDensity.current) { cell.roundToPx() }.coerceAtLeast(64)
    Column(Modifier.clip(GridPhotoShape), verticalArrangement = Arrangement.spacedBy(gap)) {
        photos.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { p ->
                    val thumb = conversationId?.let { rememberAttachImage(AttachImage.Sent(it, p.path), px) }
                    Box(
                        Modifier.testTag("sent-photo").size(cell).background(c.fill)
                            .clickable(role = Role.Image, onClickLabel = stringResource(R.string.attach_view_large)) { onOpen(p) },
                    ) {
                        thumb?.let { Image(it, p.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
        }
    }
}

/**
 * The photos generated by ULTRON-PRO are in the same grid as the user attachments (1 picture in one large sheet, 2 pictures side by side, 3 pictures in three columns), click on it to view it on the app’s viewing page.
 * The path comes from the tool results, and the answer text is not parsed; it is not decoded when conversationId is null (the old record has no conversation).
 */
@Composable
internal fun GeneratedPhotos(photos: List<GeneratedPhoto>, conversationId: String?, maxWidth: Dp) {
    if (conversationId == null || photos.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = UltronProTheme.colors
    val cols = PhotoGrid.columns(photos.size)
    val gap = 4.dp
    val cell = minOf(if (cols == 1) SingleWidth else if (cols == 2) 118.dp else 96.dp, maxWidth)
    val px = with(LocalDensity.current) { cell.roundToPx() }.coerceAtLeast(64)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
        photos.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { p ->
                    val thumb = rememberAttachImage(AttachImage.Sent(conversationId, p.path), px)
                    Box(
                        Modifier.testTag("generated-photo").size(cell).clip(GridPhotoShape).background(c.fill)
                            .clickable(role = Role.Image, onClickLabel = stringResource(R.string.attach_view_large)) {
                                scope.launch {
                                    if (!AttachFiles.openSent(context, conversationId, p.path)) {
                                        Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                    ) {
                        thumb?.let { Image(it, p.path.substringAfterLast('/'), Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SentFileCard(f: AttachmentMessage.Item, maxWidth: Dp, onClick: () -> Unit) {    val c = UltronProTheme.colors
    Row(
        Modifier.testTag("sent-file").widthIn(min = minOf(220.dp, maxWidth), max = maxWidth).cardSurface(c, FileCardShape).clip(FileCardShape)
            .clickable(onClickLabel = stringResource(R.string.chat_open), role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TypeBadge(f.name, Modifier.size(38.dp, 44.dp), small = false)
        Column(Modifier.weight(1f, fill = false)) {
            Text(f.name, style = FileCardName, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.size, style = ChipMeta, color = c.ink3, maxLines = 1)
        }
    }
}

/** File type corner mark: color according to extension, write extension above. */
@Composable
private fun TypeBadge(name: String, modifier: Modifier, small: Boolean) {
    val shape = RoundedCornerShape(if (small) UltronProRadius.Micro else UltronProRadius.Tile)
    Box(modifier.background(badgeColor(FileBadge.kind(name), UltronProTheme.colors), shape), contentAlignment = Alignment.Center) {
        Text(FileBadge.text(name), style = if (small) BadgeSmall else BadgeLarge, color = Color.White, maxLines = 1)
    }
}

private fun badgeColor(kind: FileBadge.Kind, c: UltronProColors): Color = when (kind) {
    FileBadge.Kind.Pdf -> c.bad
    FileBadge.Kind.Sheet -> c.ok
    FileBadge.Kind.Doc -> c.accent
    FileBadge.Kind.Slides -> c.warnSolid
    FileBadge.Kind.Archive, FileBadge.Kind.Other -> NeutralBadge
}

/** Thumbnails are explained to this size (pixels): panel grid, small squares ready to be sent, single large image. */
private const val RECENT_PX = 256
private const val TRAY_PX = 180
private const val SINGLE_PX = 640

private val SingleWidth = 200.dp
private val NeutralBadge = Color(0xFF8E8E93)
private val CellShape = RoundedCornerShape(UltronProRadius.BubbleTail)
private val ChipShape = UltronProShapes.Chip
private val GridPhotoShape = UltronProShapes.Button
private val FileCardShape = UltronProShapes.Button
private val BadgeText = UltronProType.Hint.copy(fontWeight = FontWeight.SemiBold)
private val BadgeSmall = UltronProType.Micro.copy(fontWeight = FontWeight.Bold)
private val BadgeLarge = UltronProType.Micro.copy(fontWeight = FontWeight.Bold)
private val ChipName = UltronProType.Hint.copy(fontWeight = FontWeight.Medium)
private val ChipMeta = UltronProType.Micro
private val FileCardName = UltronProType.Body.copy(fontWeight = FontWeight.Medium)
