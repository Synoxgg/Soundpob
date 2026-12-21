package com.synox.soundpad

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class SoundItem(
    val id: String,
    val name: String,
    val fileName: String,
    val colorHex: String
)

object SoundStore {
    private const val PREFS_NAME = "soundpad_prefs"
    private const val KEY_SOUNDS = "sounds_json"

    private val palette = listOf(
        "#00E5FF", "#FF4081", "#7C4DFF", "#00E676",
        "#FFAB40", "#FF5252", "#40C4FF", "#E040FB"
    )

    private fun soundsDir(context: Context): File {
        val dir = File(context.filesDir, "sounds")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getFile(context: Context, item: SoundItem): File {
        return File(soundsDir(context), item.fileName)
    }

    fun getAll(context: Context): MutableList<SoundItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SOUNDS, "[]") ?: "[]"
        val list = mutableListOf<SoundItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val item = SoundItem(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    fileName = obj.getString("fileName"),
                    colorHex = obj.optString("colorHex", "#00E5FF")
                )
                if (getFile(context, item).exists()) {
                    list.add(item)
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun saveAll(context: Context, items: List<SoundItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("fileName", item.fileName)
                put("colorHex", item.colorHex)
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SOUNDS, arr.toString())
            .apply()
    }

    fun importFromUri(context: Context, uri: Uri): SoundItem? {
        return try {
            val existing = getAll(context)
            val displayName = resolveDisplayName(context, uri)
                ?.substringBeforeLast(".")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Sound ${existing.size + 1}"

            val id = UUID.randomUUID().toString()
            val fileName = "snd_${System.currentTimeMillis()}_${id.take(6)}.audio"
            val destFile = File(soundsDir(context), fileName)

            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null

            val color = palette[existing.size % palette.size]
            val item = SoundItem(id = id, name = displayName, fileName = fileName, colorHex = color)
            existing.add(item)
            saveAll(context, existing)
            item
        } catch (_: Exception) {
            null
        }
    }

    fun rename(context: Context, id: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val items = getAll(context).map {
            if (it.id == id) it.copy(name = clean) else it
        }
        saveAll(context, items)
    }

    fun delete(context: Context, id: String) {
        val items = getAll(context)
        val target = items.find { it.id == id }
        if (target != null) {
            getFile(context, target).delete()
            items.removeAll { it.id == id }
            saveAll(context, items)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
