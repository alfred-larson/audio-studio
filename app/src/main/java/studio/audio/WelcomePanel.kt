package studio.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WelcomePanel(vm: StudioViewModel, open: () -> Unit, library: (Boolean) -> Unit) {
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    if (vm.busy) {
        StudioCard {
            SectionTitle(if (vm.restoring) appText(R.string.ui_welcome_panel_restoring_project) else appText(R.string.ui_opening_track), icon = Glyph.AudioFile)
            if (vm.loadProgress == null) {
                Spacer(Modifier.height(18.dp))
                StudioProgress(Modifier.fillMaxWidth())
            }
        }
        return
    }
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier.fillMaxWidth().studioGlass(),
        shape = shape, color = studioPanelColor, border = studioPanelBorder, contentColor = scheme.onSurface
    ) {
        Column {
            if (!LocalVisualMode.current.simple) {
                RecordIllustration(Modifier.fillMaxWidth().height(126.dp))
            }
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 16.dp, top = 14.dp)) {
                Text(appText(R.string.ui_what_shall_we_play), fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp)
                Spacer(Modifier.height(14.dp))
                StudioButton(
                    onClick = { haptics.click(); library(true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                ) {
                    StudioIcon(Glyph.Search, null, Modifier.size(21.dp))
                    Spacer(Modifier.width(9.dp))
                    Text(appText(R.string.ui_welcome_panel_find_music), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(10.dp))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val tall = maxWidth < 288.dp * LocalDensity.current.fontScale
                    if (tall) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OpenEntry(Modifier.fillMaxWidth(), Glyph.AudioFile, appText(R.string.ui_open_file), open)
                            OpenEntry(Modifier.fillMaxWidth(), Glyph.QueueMusic, appText(R.string.ui_my_music)) { library(false) }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OpenEntry(Modifier.weight(1f), Glyph.AudioFile, appText(R.string.ui_open_file), open)
                            OpenEntry(Modifier.weight(1f), Glyph.QueueMusic, appText(R.string.ui_my_music)) { library(false) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OpenEntry(modifier: Modifier, icon: Glyph, title: String, onClick: () -> Unit) {
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    val click = { haptics.click(); onClick() }
    @Composable fun Label() {
        StudioIcon(icon, null, Modifier.size(19.dp), tint = scheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
    val theme = LocalAppearance.current
    if (theme.liquidGlass || theme.expressive) {
        StudioButton(click, modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(6.dp),
            style = if (theme.expressive) ButtonStyle.TONAL else ButtonStyle.OUTLINE) { Label() }
    } else {
        Row(modifier.clip(studioButtonShape).background(scheme.primaryContainer)
            .clickable(onClick = click).heightIn(min = 48.dp).padding(6.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { Label() }
    }
}
