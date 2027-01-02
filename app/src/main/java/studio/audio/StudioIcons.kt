package studio.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.sharp.ArrowBack
import androidx.compose.material.icons.automirrored.sharp.Undo
import androidx.compose.material.icons.automirrored.sharp.Redo
import androidx.compose.material.icons.automirrored.sharp.ArrowForward
import androidx.compose.material.icons.automirrored.sharp.ShowChart
import androidx.compose.material.icons.automirrored.sharp.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.sharp.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

// Render the system numeral in the lower opening of the Material replay
// icon. Mirror only the arrow and keep the two digits on the same baseline.
private fun Modifier.seekLabel(forward: Boolean, ink: Color) = drawWithCache {
    val digit = android.graphics.Path()
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textSize = 100f
    }
    paint.getTextPath("5", 0, 1, 0f, 0f, digit)
    val path = digit.asComposePath()
    val bounds = path.getBounds()
    val factor = size.height * (5.85f / 24f) / bounds.height.coerceAtLeast(1f)
    digit.transform(android.graphics.Matrix().apply {
        setScale(factor, factor)
        postTranslate(size.width * .5f - factor * bounds.center.x, size.height * .6f - factor * bounds.center.y)
    })
    onDrawWithContent {
        if (forward) scale(-1f, 1f) { this@onDrawWithContent.drawContent() } else drawContent()
        drawPath(path, ink)
    }
}

enum class Glyph(val rounded: ImageVector, val outlined: ImageVector, val sharp: ImageVector) {
    Info(Icons.Rounded.Info, Icons.Outlined.Info, Icons.Sharp.Info),
    Deselect(Icons.Rounded.Deselect, Icons.Outlined.Deselect, Icons.Sharp.Deselect),
    Pin(Icons.Rounded.PushPin, Icons.Outlined.PushPin, Icons.Sharp.PushPin),
    Save(Icons.Rounded.Save, Icons.Outlined.Save, Icons.Sharp.Save),
    Bookmark(Icons.Rounded.Bookmark, Icons.Outlined.Bookmark, Icons.Sharp.Bookmark),
    Favorite(Icons.Rounded.Favorite, Icons.Outlined.Favorite, Icons.Sharp.Favorite),
    Heart(Icons.Rounded.FavoriteBorder, Icons.Outlined.FavoriteBorder, Icons.Sharp.FavoriteBorder),
    Shuffle(Icons.Rounded.Shuffle, Icons.Outlined.Shuffle, Icons.Sharp.Shuffle),
    More(Icons.Rounded.MoreHoriz, Icons.Outlined.MoreHoriz, Icons.Sharp.MoreHoriz),
    NextInQueue(Icons.Rounded.QueuePlayNext, Icons.Outlined.QueuePlayNext, Icons.Sharp.QueuePlayNext),
    Edit(Icons.Rounded.Edit, Icons.Outlined.Edit, Icons.Sharp.Edit),
    Delete(Icons.Rounded.DeleteOutline, Icons.Outlined.DeleteOutline, Icons.Sharp.DeleteOutline),
    Up(Icons.Rounded.ArrowUpward, Icons.Outlined.ArrowUpward, Icons.Sharp.ArrowUpward),
    Down(Icons.Rounded.ArrowDownward, Icons.Outlined.ArrowDownward, Icons.Sharp.ArrowDownward),
    Library(Icons.Rounded.LibraryMusic, Icons.Outlined.LibraryMusic, Icons.Sharp.LibraryMusic),
    Visible(Icons.Rounded.Visibility, Icons.Outlined.Visibility, Icons.Sharp.Visibility),
    Hidden(Icons.Rounded.VisibilityOff, Icons.Outlined.VisibilityOff, Icons.Sharp.VisibilityOff),
    Drag(Icons.Rounded.DragIndicator, Icons.Outlined.DragIndicator, Icons.Sharp.DragIndicator),
    SelectAll(Icons.Rounded.SelectAll, Icons.Outlined.SelectAll, Icons.Sharp.SelectAll),
    Undo(Icons.AutoMirrored.Rounded.Undo, Icons.AutoMirrored.Outlined.Undo, Icons.AutoMirrored.Sharp.Undo),
    Redo(Icons.AutoMirrored.Rounded.Redo, Icons.AutoMirrored.Outlined.Redo, Icons.AutoMirrored.Sharp.Redo),
    Bypass(Icons.Rounded.Hearing, Icons.Outlined.Hearing, Icons.Sharp.Hearing),
    Back(Icons.AutoMirrored.Rounded.ArrowBack, Icons.AutoMirrored.Outlined.ArrowBack, Icons.AutoMirrored.Sharp.ArrowBack),
    Forward(Icons.AutoMirrored.Rounded.ArrowForward, Icons.AutoMirrored.Outlined.ArrowForward, Icons.AutoMirrored.Sharp.ArrowForward),
    Video(Icons.Rounded.SmartDisplay, Icons.Outlined.SmartDisplay, Icons.Sharp.SmartDisplay),
    Cloud(Icons.Rounded.CloudQueue, Icons.Outlined.CloudQueue, Icons.Sharp.CloudQueue),
    Waves(Icons.Rounded.Waves, Icons.Outlined.Waves, Icons.Sharp.Waves),
    Speaker(Icons.Rounded.Speaker, Icons.Outlined.Speaker, Icons.Sharp.Speaker),
    ShowChart(Icons.AutoMirrored.Rounded.ShowChart, Icons.AutoMirrored.Outlined.ShowChart, Icons.AutoMirrored.Sharp.ShowChart),
    AccessTime(Icons.Rounded.AccessTime, Icons.Outlined.AccessTime, Icons.Sharp.AccessTime),
    Headphones(Icons.Rounded.Headphones, Icons.Outlined.Headphones, Icons.Sharp.Headphones),
    FastRewind(Icons.Rounded.FastRewind, Icons.Outlined.FastRewind, Icons.Sharp.FastRewind),
    FilterAlt(Icons.Rounded.FilterAlt, Icons.Outlined.FilterAlt, Icons.Sharp.FilterAlt),
    ContentCut(Icons.Rounded.ContentCut, Icons.Outlined.ContentCut, Icons.Sharp.ContentCut),
    SurroundSound(Icons.Rounded.SurroundSound, Icons.Outlined.SurroundSound, Icons.Sharp.SurroundSound),
    Equalizer(Icons.Rounded.Equalizer, Icons.Outlined.Equalizer, Icons.Sharp.Equalizer),
    Compress(Icons.Rounded.Compress, Icons.Outlined.Compress, Icons.Sharp.Compress),
    MonitorHeart(Icons.Rounded.MonitorHeart, Icons.Outlined.MonitorHeart, Icons.Sharp.MonitorHeart),
    AutoAwesome(Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, Icons.Sharp.AutoAwesome),
    Tune(Icons.Rounded.Tune, Icons.Outlined.Tune, Icons.Sharp.Tune),
    Lyrics(Icons.Rounded.Lyrics, Icons.Outlined.Lyrics, Icons.Sharp.Lyrics),
    Translate(Icons.Rounded.Translate, Icons.Outlined.Translate, Icons.Sharp.Translate),
    ExpandMore(Icons.Rounded.ExpandMore, Icons.Outlined.ExpandMore, Icons.Sharp.ExpandMore),
    Add(Icons.Rounded.Add, Icons.Outlined.Add, Icons.Sharp.Add),
    Remove(Icons.Rounded.Remove, Icons.Outlined.Remove, Icons.Sharp.Remove),
    Close(Icons.Rounded.Close, Icons.Outlined.Close, Icons.Sharp.Close),
    Check(Icons.Rounded.Check, Icons.Outlined.Check, Icons.Sharp.Check),
    DarkMode(Icons.Rounded.DarkMode, Icons.Outlined.DarkMode, Icons.Sharp.DarkMode),
    LightMode(Icons.Rounded.LightMode, Icons.Outlined.LightMode, Icons.Sharp.LightMode),
    Palette(Icons.Rounded.Palette, Icons.Outlined.Palette, Icons.Sharp.Palette),
    BatterySaver(Icons.Rounded.BatterySaver, Icons.Outlined.BatterySaver, Icons.Sharp.BatterySaver),
    Search(Icons.Rounded.Search, Icons.Outlined.Search, Icons.Sharp.Search),
    Refresh(Icons.Rounded.Refresh, Icons.Outlined.Refresh, Icons.Sharp.Refresh),
    FolderOpen(Icons.Rounded.FolderOpen, Icons.Outlined.FolderOpen, Icons.Sharp.FolderOpen),
    Link(Icons.Rounded.Link, Icons.Outlined.Link, Icons.Sharp.Link),
    Paste(Icons.Rounded.ContentPaste, Icons.Outlined.ContentPaste, Icons.Sharp.ContentPaste),
    QueueMusic(Icons.AutoMirrored.Rounded.QueueMusic, Icons.AutoMirrored.Outlined.QueueMusic, Icons.AutoMirrored.Sharp.QueueMusic),
    AudioFile(Icons.Rounded.AudioFile, Icons.Outlined.AudioFile, Icons.Sharp.AudioFile),
    GraphicEq(Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq, Icons.Sharp.GraphicEq),
    Mic(Icons.Rounded.Mic, Icons.Outlined.Mic, Icons.Sharp.Mic),
    Phone(Icons.Rounded.Smartphone, Icons.Outlined.Smartphone, Icons.Sharp.Smartphone),
    Copy(Icons.Rounded.ContentCopy, Icons.Outlined.ContentCopy, Icons.Sharp.ContentCopy),
    MusicNote(Icons.Rounded.MusicNote, Icons.Outlined.MusicNote, Icons.Sharp.MusicNote),
    Album(Icons.Rounded.Album, Icons.Outlined.Album, Icons.Sharp.Album),
    PlayArrow(Icons.Rounded.PlayArrow, Icons.Outlined.PlayArrow, Icons.Sharp.PlayArrow),
    Pause(Icons.Rounded.Pause, Icons.Outlined.Pause, Icons.Sharp.Pause),
    SkipPrevious(Icons.Rounded.SkipPrevious, Icons.Outlined.SkipPrevious, Icons.Sharp.SkipPrevious),
    SkipNext(Icons.Rounded.SkipNext, Icons.Outlined.SkipNext, Icons.Sharp.SkipNext),
    Replay5(Icons.Rounded.Replay, Icons.Outlined.Replay, Icons.Sharp.Replay),
    Forward5(Icons.Rounded.Replay, Icons.Outlined.Replay, Icons.Sharp.Replay),
    Repeat(Icons.Rounded.Repeat, Icons.Outlined.Repeat, Icons.Sharp.Repeat),
    RepeatOne(Icons.Rounded.RepeatOne, Icons.Outlined.RepeatOne, Icons.Sharp.RepeatOne),
    RestartAlt(Icons.Rounded.RestartAlt, Icons.Outlined.RestartAlt, Icons.Sharp.RestartAlt),
    Download(Icons.Rounded.Download, Icons.Outlined.Download, Icons.Sharp.Download)
}

@Composable
fun StudioIcon(
    imageVector: Glyph,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current
) {
    val a = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    val ink = if (tint == scheme.onSurface) scheme.secondary else tint
    val scaled = modifier.scale(a.iconScale / 100f)
    Icon(
        imageVector = when (a.iconStyle) {
            IconStyle.ROUNDED -> imageVector.rounded
            IconStyle.OUTLINED -> imageVector.outlined
            IconStyle.SHARP -> imageVector.sharp
        },
        contentDescription = contentDescription,
        // Only scale the glyph. The original touch target and disabled state stay intact.
        modifier = when (imageVector) {
            Glyph.Replay5, Glyph.Forward5 -> scaled.seekLabel(imageVector == Glyph.Forward5, ink)
            else -> scaled
        },
        tint = ink
    )
}

@Composable
fun StudioActionButton(
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.size(44.dp),
    style: ButtonStyle = LocalAppearance.current.buttonStyle,
    playing: Boolean = false,
    join: ButtonJoin? = null,
    content: @Composable () -> Unit
) {
    val a = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    if (a.liquidGlass) {
        LiquidAction(onClick, modifier, enabled, androidx.compose.foundation.layout.PaddingValues(0.dp), style = style) {
            content()
        }
        return
    }
    val source = remember { MutableInteractionSource() }
    val shape = studioPressShape(source, playing, join)
    val outline = style == ButtonStyle.OUTLINE
    val trip = LocalTripPhase.current.takeIf { enabled && style == ButtonStyle.FILLED }
    FilledIconButton(
        enabled = enabled,
        onClick = onClick,
        shape = shape, interactionSource = source,
        modifier = if (outline) modifier.border(
            BorderStroke(1.5.dp, if (enabled) scheme.primary else scheme.outline), shape
        ) else modifier.tripFill(trip, a.dark, shape, .35f),
        colors = when (style) {
            ButtonStyle.FILLED -> if (trip == null) IconButtonDefaults.filledIconButtonColors()
                else IconButtonDefaults.filledIconButtonColors(containerColor = Color.Transparent, contentColor = a.tripInk)
            ButtonStyle.TONAL -> IconButtonDefaults.filledIconButtonColors(
                containerColor = scheme.primaryContainer, contentColor = scheme.primary
            )
            ButtonStyle.OUTLINE -> IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Transparent, contentColor = scheme.primary
            )
        },
        content = content
    )
}
