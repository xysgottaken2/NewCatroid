package org.catrobat.catroid.apkbuild

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Layout of the loading (splash) screen of an exported app.
 *
 * The same spec drives the editor preview and the exported app's real splash
 * ([SplashRenderer] renders both), so the preview is exactly what ships.
 *
 * Units are resolution independent:
 *  - `x` / `y` are normalized (0..1) and place the *center* of an element;
 *  - `width` is a fraction of the screen width, `height` a fraction of the
 *    screen height;
 *  - text `size` is a percentage of the screen height;
 *  - image references are plain file names inside the splash image folder
 *    (`splash_editor/images/` in the project, `assets/splash/` in the APK).
 */
data class SplashSpec(
    var backgroundColor: String = DEFAULT_BACKGROUND,
    var backgroundImageName: String? = null,
    var backgroundScale: String = SCALE_FILL,
    val elements: MutableList<SplashElement> = mutableListOf()
) {

    fun toJson(): JSONObject = JSONObject().apply {
        put("background_color", backgroundColor)
        put("background_image", backgroundImageName ?: JSONObject.NULL)
        put("background_scale", backgroundScale)
        put("elements", JSONArray().apply { elements.forEach { put(it.toJson()) } })
    }

    /** File names of every image the spec references (background + image layers). */
    fun imageNames(): List<String> {
        val names = LinkedHashSet<String>()
        backgroundImageName?.let { names.add(it) }
        elements.forEach { element -> (element as? SplashElement.Image)?.name?.let { names.add(it) } }
        return names.toList()
    }

    fun deepCopy(): SplashSpec = fromJson(toJson())

    companion object {
        const val DEFAULT_BACKGROUND = "#0B2036"
        const val SCALE_FILL = "fill"
        const val SCALE_FIT = "fit"
        const val SCALE_STRETCH = "stretch"
        const val FONT_SANS = "sans-serif"
        const val FONT_SERIF = "serif"
        const val FONT_MONO = "monospace"
        const val FONT_CASUAL = "casual"
        const val FONT_CURSIVE = "cursive"
        const val ALIGN_LEFT = "left"
        const val ALIGN_CENTER = "center"
        const val ALIGN_RIGHT = "right"

        val FONTS = listOf(FONT_SANS, FONT_SERIF, FONT_MONO, FONT_CASUAL, FONT_CURSIVE)
        val ALIGNMENTS = listOf(ALIGN_LEFT, ALIGN_CENTER, ALIGN_RIGHT)
        val SCALES = listOf(SCALE_FILL, SCALE_FIT, SCALE_STRETCH)

        /** Mirrors the built-in splash: icon, app name, progress bar, status. */
        fun default(appName: String): SplashSpec = SplashSpec(
            elements = mutableListOf(
                SplashElement.Image(
                    isIcon = true, x = 0.5f, y = 0.32f, width = 0.22f, height = 0.22f,
                    scale = SCALE_FIT
                ),
                SplashElement.Text(
                    text = appName, size = 5.2f, color = "#FFFFFF", font = FONT_SANS,
                    bold = true, italic = false, align = ALIGN_CENTER,
                    width = 0.9f, x = 0.5f, y = 0.62f
                ),
                SplashElement.Progress(
                    width = 0.45f, height = 0.012f, color = "#7FC4E8", x = 0.5f, y = 0.83f
                ),
                SplashElement.Status(
                    size = 2.2f, color = "#7FC4E8", x = 0.5f, y = 0.92f
                )
            )
        )

        fun fromJson(json: JSONObject): SplashSpec {
            val spec = SplashSpec(
                backgroundColor = json.optString("background_color", DEFAULT_BACKGROUND),
                backgroundImageName = json.optString("background_image", "").ifEmpty { null },
                backgroundScale = json.optString("background_scale", SCALE_FILL)
            )
            val elements = json.optJSONArray("elements") ?: JSONArray()
            for (index in 0 until elements.length()) {
                val element = SplashElement.fromJson(elements.optJSONObject(index) ?: continue)
                if (element != null) spec.elements.add(element)
            }
            return spec
        }
    }
}

sealed class SplashElement {

    abstract var x: Float
    abstract var y: Float
    abstract var rotation: Float
    abstract var opacity: Float

    fun toJson(): JSONObject = JSONObject().apply {
        put("x", x.toDouble())
        put("y", y.toDouble())
        put("rotation", rotation.toDouble())
        put("opacity", opacity.toDouble())
        when (val element = this@SplashElement) {
            is Image -> {
                put("type", "image")
                put("name", element.name ?: JSONObject.NULL)
                put("icon", element.isIcon)
                put("width", element.width.toDouble())
                put("height", element.height.toDouble())
                put("scale", element.scale)
            }
            is Text -> {
                put("type", "text")
                put("text", element.text)
                put("size", element.size.toDouble())
                put("color", element.color)
                put("font", element.font)
                put("bold", element.bold)
                put("italic", element.italic)
                put("align", element.align)
                put("width", element.width.toDouble())
            }
            is Progress -> {
                put("type", "progress")
                put("width", element.width.toDouble())
                put("height", element.height.toDouble())
                put("color", element.color)
            }
            is Status -> {
                put("type", "status")
                put("size", element.size.toDouble())
                put("color", element.color)
            }
        }
    }

    data class Image(
        var name: String? = null,
        var isIcon: Boolean = false,
        override var x: Float = 0.5f,
        override var y: Float = 0.5f,
        var width: Float = 0.3f,
        var height: Float = 0.3f,
        var scale: String = SplashSpec.SCALE_FIT,
        override var rotation: Float = 0f,
        override var opacity: Float = 1f
    ) : SplashElement()

    data class Text(
        var text: String = "Title",
        var size: Float = 5f,
        var color: String = "#FFFFFF",
        var font: String = SplashSpec.FONT_SANS,
        var bold: Boolean = true,
        var italic: Boolean = false,
        var align: String = SplashSpec.ALIGN_CENTER,
        var width: Float = 0.8f,
        override var x: Float = 0.5f,
        override var y: Float = 0.5f,
        override var rotation: Float = 0f,
        override var opacity: Float = 1f
    ) : SplashElement()

    data class Progress(
        var width: Float = 0.45f,
        var height: Float = 0.012f,
        var color: String = "#7FC4E8",
        override var x: Float = 0.5f,
        override var y: Float = 0.83f,
        override var rotation: Float = 0f,
        override var opacity: Float = 1f
    ) : SplashElement()

    data class Status(
        var size: Float = 2.2f,
        var color: String = "#7FC4E8",
        override var x: Float = 0.5f,
        override var y: Float = 0.92f,
        override var rotation: Float = 0f,
        override var opacity: Float = 1f
    ) : SplashElement()

    companion object {
        fun fromJson(json: JSONObject): SplashElement? = try {
            val x = json.optDouble("x", 0.5).toFloat()
            val y = json.optDouble("y", 0.5).toFloat()
            val rotation = json.optDouble("rotation", 0.0).toFloat()
            val opacity = json.optDouble("opacity", 1.0).toFloat()
            when (json.optString("type")) {
                "image" -> Image(
                    name = json.optString("name", "").ifEmpty { null },
                    isIcon = json.optBoolean("icon", false),
                    x = x, y = y,
                    width = json.optDouble("width", 0.3).toFloat(),
                    height = json.optDouble("height", 0.3).toFloat(),
                    scale = json.optString("scale", SplashSpec.SCALE_FIT),
                    rotation = rotation, opacity = opacity
                )
                "text" -> Text(
                    text = json.optString("text", ""),
                    size = json.optDouble("size", 5.0).toFloat(),
                    color = json.optString("color", "#FFFFFF"),
                    font = json.optString("font", SplashSpec.FONT_SANS),
                    bold = json.optBoolean("bold", true),
                    italic = json.optBoolean("italic", false),
                    align = json.optString("align", SplashSpec.ALIGN_CENTER),
                    width = json.optDouble("width", 0.8).toFloat(),
                    x = x, y = y, rotation = rotation, opacity = opacity
                )
                "progress" -> Progress(
                    width = json.optDouble("width", 0.45).toFloat(),
                    height = json.optDouble("height", 0.012).toFloat(),
                    color = json.optString("color", "#7FC4E8"),
                    x = x, y = y, rotation = rotation, opacity = opacity
                )
                "status" -> Status(
                    size = json.optDouble("size", 2.2).toFloat(),
                    color = json.optString("color", "#7FC4E8"),
                    x = x, y = y, rotation = rotation, opacity = opacity
                )
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * The options the export writes into `assets/export_config.json` and the
 * exported app reads on startup: the loading screen spec and whether the terms
 * of use are accepted automatically.
 */
object ExportConfig {

    const val ASSET_NAME = "export_config.json"
    const val SPLASH_ASSET_DIR = "splash/"

    fun buildJson(autoAcceptTerms: Boolean, splash: SplashSpec?): String {
        val json = JSONObject()
        json.put("auto_accept_terms", autoAcceptTerms)
        if (splash != null) {
            json.put("splash", splash.toJson())
        }
        return json.toString(2)
    }

    fun autoAcceptTerms(context: Context): Boolean = read(context)?.optBoolean("auto_accept_terms", false) ?: false

    fun loadSplashSpec(context: Context): SplashSpec? = try {
        read(context)?.optJSONObject("splash")?.let { SplashSpec.fromJson(it) }
    } catch (e: Exception) {
        null
    }

    private fun read(context: Context): JSONObject? = try {
        JSONObject(context.assets.open(ASSET_NAME).use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (e: Exception) {
        null
    }
}

/** Stores the editor's spec inside the project (`splash_editor/`). */
object SplashPersistence {

    private const val DIR_NAME = "splash_editor"
    private const val IMAGES_DIR = "images"
    private const val SPEC_FILE = "splash.json"

    fun imagesDir(projectDir: java.io.File): java.io.File = java.io.File(java.io.File(projectDir, DIR_NAME), IMAGES_DIR)

    fun save(projectDir: java.io.File, spec: SplashSpec) {
        try {
            val dir = java.io.File(projectDir, DIR_NAME)
            dir.mkdirs()
            imagesDir(projectDir).mkdirs()
            java.io.File(dir, SPEC_FILE).writeText(spec.toJson().toString(2))
        } catch (e: Exception) {
            // The spec is an optional extra - never break the export over it.
        }
    }

    fun load(projectDir: java.io.File): SplashSpec? = try {
        val file = java.io.File(java.io.File(projectDir, DIR_NAME), SPEC_FILE)
        if (file.isFile) SplashSpec.fromJson(JSONObject(file.readText())) else null
    } catch (e: Exception) {
        null
    }
}
