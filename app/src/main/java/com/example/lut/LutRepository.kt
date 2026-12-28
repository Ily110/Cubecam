package com.example.lut

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.UUID

/**
 * Lightweight file-backed repository storing .cube files in filesDir/luts/
 * with a tiny JSON index for instant startup and zero database overhead.
 */
class LutRepository(private val context: Context) {

    private val lutsDir: File = File(context.filesDir, "luts").apply { mkdirs() }
    private val indexFile: File = File(lutsDir, "index.json")
    private val lutCache = HashMap<String, CubeLut>()

    suspend fun loadPresets(): List<LutPreset> = withContext(Dispatchers.IO) {
        val existing = readIndex().filter { File(lutsDir, it.fileName).exists() }.toMutableList()
        val existingIds = existing.map { it.id }.toHashSet()
        val missingSpecs = BuiltInLuts.specs.filter { it.id !in existingIds }
        if (missingSpecs.isNotEmpty()) {
            val newlySeeded = seedSpecs(missingSpecs)
            existing.addAll(newlySeeded)
            writeIndex(existing)
        }
        existing
    }

    suspend fun loadCubeLut(preset: LutPreset): CubeLut? = withContext(Dispatchers.IO) {
        lutCache[preset.id]?.let { return@withContext it }
        val file = File(lutsDir, preset.fileName)
        if (!file.exists()) return@withContext null
        val result = FileInputStream(file).use { stream ->
            CubeLutParser.parse(stream, preset.id, preset.name)
        }
        if (result is CubeLutParser.ParseResult.Success) {
            lutCache[preset.id] = result.lut
            result.lut
        } else {
            null
        }
    }

    suspend fun importCubeUri(uri: Uri): Result<Pair<LutPreset, CubeLut>> = withContext(Dispatchers.IO) {
        try {
            val displayName = resolveDisplayName(uri)
                ?.removeSuffix(".cube")
                ?.removeSuffix(".CUBE")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Custom LUT"

            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext Result.failure(IllegalStateException("Could not open selected file"))

            if (rawBytes.size > 16 * 1024 * 1024) {
                return@withContext Result.failure(IllegalArgumentException(".cube file exceeds 16 MB limit"))
            }

            val id = "user_${UUID.randomUUID().toString().take(8)}"
            val parseResult = CubeLutParser.parse(
                ByteArrayInputStream(rawBytes),
                id = id,
                fallbackName = displayName
            )
            when (parseResult) {
                is CubeLutParser.ParseResult.Error -> {
                    Result.failure(IllegalArgumentException(parseResult.message))
                }
                is CubeLutParser.ParseResult.Success -> {
                    val lut = parseResult.lut
                    val fileName = "$id.cube"
                    File(lutsDir, fileName).writeBytes(rawBytes)
                    val preset = LutPreset(
                        id = id,
                        name = lut.name,
                        size = lut.size,
                        accentArgb = lut.accentArgb,
                        fileName = fileName,
                        isBuiltIn = false
                    )
                    val current = readIndex().toMutableList()
                    current.add(preset)
                    writeIndex(current)
                    lutCache[id] = lut
                    Result.success(preset to lut)
                }
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun deletePreset(presetId: String): List<LutPreset> = withContext(Dispatchers.IO) {
        val current = readIndex().toMutableList()
        val removed = current.find { it.id == presetId }
        if (removed != null && !removed.isBuiltIn) {
            File(lutsDir, removed.fileName).delete()
            current.remove(removed)
            lutCache.remove(presetId)
            writeIndex(current)
        }
        current
    }

    private fun seedSpecs(specs: List<BuiltInLuts.Spec>): List<LutPreset> {
        val seeded = mutableListOf<LutPreset>()
        for (spec in specs) {
            val content = BuiltInLuts.generateCubeFileText(spec)
            val file = File(lutsDir, spec.fileName)
            file.writeText(content, Charsets.UTF_8)
            val parsed = CubeLutParser.parse(
                ByteArrayInputStream(content.toByteArray(Charsets.UTF_8)),
                id = spec.id,
                fallbackName = spec.name
            )
            if (parsed is CubeLutParser.ParseResult.Success) {
                lutCache[spec.id] = parsed.lut
                seeded.add(
                    LutPreset(
                        id = spec.id,
                        name = spec.name,
                        size = parsed.lut.size,
                        accentArgb = parsed.lut.accentArgb,
                        fileName = spec.fileName,
                        isBuiltIn = true
                    )
                )
            }
        }
        return seeded
    }

    private fun readIndex(): List<LutPreset> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        LutPreset(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            size = obj.getInt("size"),
                            accentArgb = obj.getLong("accentArgb"),
                            fileName = obj.getString("fileName"),
                            isBuiltIn = obj.optBoolean("isBuiltIn", false)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeIndex(list: List<LutPreset>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("size", p.size)
                    put("accentArgb", p.accentArgb)
                    put("fileName", p.fileName)
                    put("isBuiltIn", p.isBuiltIn)
                }
            )
        }
        indexFile.writeText(arr.toString(), Charsets.UTF_8)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Throwable) {
            null
        }
    }
}
