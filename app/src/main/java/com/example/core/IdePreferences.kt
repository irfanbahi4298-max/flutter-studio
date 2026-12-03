package com.example.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.project.RecentProject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.ideDataStore: DataStore<Preferences> by preferencesDataStore(name = "flutter_studio_prefs")

enum class EditorThemeOption(val id: String, val displayName: String, val assetPath: String) {
    VSCODE_DARK_PLUS("dark_plus", "VS Code Dark+", "textmate/themes/dark_plus.json"),
    DARCULA("darcula", "Darcula", "textmate/themes/darcula.json"),
    MONOKAI("monokai", "Monokai", "textmate/themes/monokai.json")
}

class IdePreferences(private val context: Context) {

    private object Keys {
        val SETUP_SKIPPED = booleanPreferencesKey("setup_skipped")
        val SETUP_COMPLETED = booleanPreferencesKey("setup_completed")
        val RECENT_PROJECTS = stringPreferencesKey("recent_projects_json")
        val EDITOR_THEME = stringPreferencesKey("editor_theme")
        val EDITOR_FONT_SIZE = floatPreferencesKey("editor_font_size")
    }

    val setupSkipped: Flow<Boolean> = context.ideDataStore.data.map { it[Keys.SETUP_SKIPPED] ?: false }
    val setupCompleted: Flow<Boolean> = context.ideDataStore.data.map { it[Keys.SETUP_COMPLETED] ?: false }

    val editorTheme: Flow<EditorThemeOption> = context.ideDataStore.data.map { prefs ->
        val saved = prefs[Keys.EDITOR_THEME] ?: EditorThemeOption.VSCODE_DARK_PLUS.id
        EditorThemeOption.entries.firstOrNull { it.id == saved } ?: EditorThemeOption.VSCODE_DARK_PLUS
    }

    val editorFontSize: Flow<Float> = context.ideDataStore.data.map { it[Keys.EDITOR_FONT_SIZE] ?: 13.5f }

    val recentProjects: Flow<List<RecentProject>> = context.ideDataStore.data.map { prefs ->
        parseRecentProjects(prefs[Keys.RECENT_PROJECTS])
    }

    suspend fun setSetupSkipped(skipped: Boolean) {
        context.ideDataStore.edit { it[Keys.SETUP_SKIPPED] = skipped }
    }

    suspend fun setSetupCompleted(completed: Boolean) {
        context.ideDataStore.edit { it[Keys.SETUP_COMPLETED] = completed }
    }

    suspend fun setEditorTheme(theme: EditorThemeOption) {
        context.ideDataStore.edit { it[Keys.EDITOR_THEME] = theme.id }
    }

    suspend fun setEditorFontSize(sizeSp: Float) {
        context.ideDataStore.edit { it[Keys.EDITOR_FONT_SIZE] = sizeSp.coerceIn(10f, 24f) }
    }

    suspend fun upsertRecentProject(project: RecentProject) {
        context.ideDataStore.edit { prefs ->
            val current = parseRecentProjects(prefs[Keys.RECENT_PROJECTS]).toMutableList()
            current.removeAll { it.path == project.path }
            current.add(0, project)
            val trimmed = current.take(15)
            prefs[Keys.RECENT_PROJECTS] = serializeRecentProjects(trimmed)
        }
    }

    suspend fun removeRecentProject(path: String) {
        context.ideDataStore.edit { prefs ->
            val current = parseRecentProjects(prefs[Keys.RECENT_PROJECTS]).filterNot { it.path == path }
            prefs[Keys.RECENT_PROJECTS] = serializeRecentProjects(current)
        }
    }

    private fun parseRecentProjects(raw: String?): List<RecentProject> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        RecentProject(
                            name = obj.optString("name"),
                            path = obj.optString("path"),
                            lastOpenedMillis = obj.optLong("lastOpenedMillis", System.currentTimeMillis()),
                            packageName = obj.optString("packageName", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeRecentProjects(list: List<RecentProject>): String {
        val array = JSONArray()
        list.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("name", item.name)
                    put("path", item.path)
                    put("lastOpenedMillis", item.lastOpenedMillis)
                    put("packageName", item.packageName)
                }
            )
        }
        return array.toString()
    }
}
