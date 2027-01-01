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

    fun initialize(application: Context) {
        val prefs = application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val saved = prefs.getString("tag", null)
        val requested = if (Build.VERSION.SDK_INT >= 33)
            application.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.language
        else null
        val selected = StudioLanguage.atLaunch(requested, saved) {
            application.resources.configuration.locales[0].language
        }
        if (saved != selected.tag) prefs.edit().putString("tag", selected.tag).apply()
        applyLanguage(application, selected)
        if (Build.VERSION.SDK_INT >= 33 && requested == null) {
            application.getSystemService(LocaleManager::class.java)?.applicationLocales =
                LocaleList.forLanguageTags(selected.tag)
        }
    }

    private fun localized(context: Context, selected: StudioLanguage): Context {
        val config = Configuration(context.resources.configuration)
        // Keep secondary system languages from overriding the default Russian resources.
        config.setLocales(LocaleList(Locale.forLanguageTag(selected.tag)))
        return context.createConfigurationContext(config)
    }

    fun activityContext(context: Context): Context = localized(context, StudioLanguage.current)

    private fun applyLanguage(application: Context, selected: StudioLanguage) {
        resources = localized(application, selected).resources
        StudioLanguage.current = selected
    }

    fun refresh(application: Context) {
        // A manual change in Android's per-app language settings also recreates
        // the activity. An empty preference must never re-enable auto-detection.
        if (Build.VERSION.SDK_INT >= 33) {
            val requested = application.getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.language
            val override = StudioLanguage.entries.firstOrNull { it.tag == requested }
            if (override != null && override != StudioLanguage.current) {
                application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .edit().putString("tag", override.tag).apply()
                applyLanguage(application, override)
                return
            }
        }
        resources = localized(application, StudioLanguage.current).resources
    }

    fun select(context: Context, selected: StudioLanguage) {
        if (selected == StudioLanguage.current) return
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString("tag", selected.tag).apply()
        applyLanguage(context.applicationContext, selected)
        if (Build.VERSION.SDK_INT >= 33) {
            val manager = context.getSystemService(LocaleManager::class.java)
            if (manager != null && !manager.applicationLocales.isEmpty) {
                manager.applicationLocales = LocaleList.forLanguageTags(selected.tag)
                return
            }
            manager?.applicationLocales = LocaleList.forLanguageTags(selected.tag)
        }
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.recreate()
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
            FittedLabel(label, Modifier.weight(1f), maximum = 14.sp,
                style = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold))
            Text(current.nativeName, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            StudioIcon(Glyph.ExpandMore, null, Modifier.size(20.dp))
        }
    }
    if (expanded) {
        StudioDialog(
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text(label) },
            text = {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    for (option in StudioLanguage.entries) {
                        val checked = current == option
                        Row(
                            Modifier.fillMaxWidth().trackSurface(option == StudioLanguage.entries.first(),
                                option == StudioLanguage.entries.last(), checked)
                                .selectable(checked, role = Role.RadioButton) {
                                expanded = false
                                StudioLocales.select(context, option)
                            }.trackInset().heightIn(min = 52.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioChoiceMark(checked, radio = true)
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
