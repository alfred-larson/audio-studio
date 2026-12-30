package studio.audio

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal object StudioLocales {
    private const val PREFERENCES = "studio-ui-language"

    @Volatile
    lateinit var resources: Resources
        private set

    private fun language(context: Context): StudioLanguage {
        val requested = if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.language
        } else {
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString("tag", null)
        }
        return StudioLanguage.from(requested ?: context.resources.configuration.locales[0].language)
    }

    private fun localized(context: Context, selected: StudioLanguage): Context {
        val config = Configuration(context.resources.configuration)
        // Keep secondary system languages from overriding the default Russian resources.
        config.setLocales(LocaleList(Locale.forLanguageTag(selected.tag)))
        return context.createConfigurationContext(config)
    }

    fun activityContext(context: Context): Context =
        if (Build.VERSION.SDK_INT >= 33) context else localized(context, language(context))

    fun refresh(application: Context) {
        val selected = language(application)
        resources = localized(application, selected).resources
        StudioLanguage.current = selected
    }

    fun select(context: Context, selected: StudioLanguage) {
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                LocaleList.forLanguageTags(selected.tag)
        } else {
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>().firstOrNull() ?: return
            activity.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit().putString("tag", selected.tag).apply()
            activity.recreate()
        }
    }
}

internal fun appText(@StringRes id: Int, vararg args: Any?): String {
    val res = StudioLocales.resources
    return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
}

@Composable
internal fun StudioLanguagePicker() {
    val context = LocalContext.current
    val current = StudioLanguage.current
    val label = appText(R.string.ui_language)
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().studioGlass(),
        shape = MaterialTheme.shapes.large,
        color = studioPanelColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = studioPanelBorder,
        onClick = { expanded = true }
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StudioIcon(Glyph.Translate, null, Modifier.size(22.dp))
            Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(current.nativeName, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            StudioIcon(Glyph.ExpandMore, null, Modifier.size(20.dp))
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(label) },
            text = {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    for (option in StudioLanguage.entries) {
                        val checked = current == option
                        Row(
                            Modifier.fillMaxWidth().selectable(checked, role = Role.RadioButton) {
                                expanded = false
                                StudioLocales.select(context, option)
                            }.heightIn(min = 52.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = checked, onClick = null)
                            Spacer(Modifier.width(14.dp))
                            Text(option.nativeName, fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { expanded = false }) { Text(appText(R.string.ui_cancel)) }
            }
        )
    }
}
