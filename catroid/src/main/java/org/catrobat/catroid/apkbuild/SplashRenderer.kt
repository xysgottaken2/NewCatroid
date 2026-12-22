package org.catrobat.catroid.apkbuild

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import org.catrobat.catroid.R

/**
 * Turns a [SplashSpec] into a real view.
 *
 * Used by the export dialog's preview and by the exported app on startup, so
 * the preview and the shipped loading screen cannot drift apart. All element
 * geometry is resolved against the exact pixel size passed in.
 */
object SplashRenderer {

    fun render(
        context: Context,
        spec: SplashSpec,
        widthPx: Int,
        heightPx: Int,
        imageLoader: (String) -> Bitmap?
    ): View {
        val root = FrameLayout(context)
        root.setBackgroundColor(parseColor(spec.backgroundColor, SplashSpec.DEFAULT_BACKGROUND))

        val backgroundName = spec.backgroundImageName
        if (backgroundName != null) {
            val bitmap = imageLoader(backgroundName)
            if (bitmap != null) {
                val background = ImageView(context)
                background.setImageBitmap(bitmap)
                background.scaleType = scaleType(spec.backgroundScale)
                root.addView(
                    background,
                    FrameLayout.LayoutParams(widthPx, heightPx)
                )
            }
        }

        var lastStatusView: TextView? = null
        for (element in spec.elements) {
            val view = buildElement(context, element, widthPx, heightPx, imageLoader) ?: continue
            if (element is SplashElement.Status) {
                lastStatusView = view as? TextView
            }
            root.addView(view)
        }
        // The status text is updated at runtime with the startup stage name; the
        // exported app finds it through this id (null-safe when the spec has no
        // status element).
        lastStatusView?.id = R.id.standalone_splash_status
        return root
    }

    /**
     * The exported app's loading screen, or `null` when the APK carries no
     * `assets/export_config.json` (then the built-in splash layout is used).
     */
    fun buildStandaloneSplash(context: Context): View? {
        return try {
            val spec = ExportConfig.loadSplashSpec(context) ?: return null
            val metrics = context.resources.displayMetrics
            render(context, spec, metrics.widthPixels, metrics.heightPixels) { name ->
                try {
                    context.assets.open("${ExportConfig.SPLASH_ASSET_DIR}$name").use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (e: Exception) {
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun buildElement(
        context: Context,
        element: SplashElement,
        widthPx: Int,
        heightPx: Int,
        imageLoader: (String) -> Bitmap?
    ): View? {
        val view: View = when (element) {
            is SplashElement.Image -> {
                val imageView = ImageView(context)
                val drawable = if (element.isIcon) {
                    try {
                        androidx.core.content.ContextCompat.getDrawable(context, context.applicationInfo.icon)
                    } catch (e: Exception) {
                        null
                    }
                } else {
                    element.name?.let(imageLoader)?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }
                }
                imageView.setImageDrawable(drawable)
                imageView.scaleType = scaleType(element.scale)
                imageView
            }
            is SplashElement.Text -> {
                val textView = TextView(context)
                textView.text = element.text
                textView.setTextColor(parseColor(element.color, "#FFFFFF"))
                textView.setTextSize(
                    TypedValue.COMPLEX_UNIT_PX,
                    element.size / 100f * heightPx
                )
                val style = (if (element.bold) Typeface.BOLD else 0) or
                    (if (element.italic) Typeface.ITALIC else 0)
                val base = when (element.font) {
                    SplashSpec.FONT_SERIF -> Typeface.SERIF
                    SplashSpec.FONT_MONO -> Typeface.MONOSPACE
                    SplashSpec.FONT_CASUAL -> Typeface.create("casual", Typeface.NORMAL)
                    SplashSpec.FONT_CURSIVE -> Typeface.create("cursive", Typeface.NORMAL)
                    else -> Typeface.SANS_SERIF
                }
                textView.typeface = Typeface.create(base, style)
                textView.gravity = when (element.align) {
                    SplashSpec.ALIGN_LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                    SplashSpec.ALIGN_RIGHT -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
                    else -> Gravity.CENTER
                }
                textView
            }
            is SplashElement.Progress -> {
                val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
                progress.isIndeterminate = true
                try {
                    progress.indeterminateTintList = ColorStateList.valueOf(parseColor(element.color, "#7FC4E8"))
                } catch (e: Exception) {
                    // Tinting is cosmetic - keep the default bar when it fails.
                }
                progress
            }
            is SplashElement.Status -> {
                val textView = TextView(context)
                textView.text = "Preparing..."
                textView.setTextColor(parseColor(element.color, "#7FC4E8"))
                textView.setTextSize(
                    TypedValue.COMPLEX_UNIT_PX,
                    element.size / 100f * heightPx
                )
                textView.gravity = Gravity.CENTER
                textView
            }
        }

        val explicitWidth: Int = when (element) {
            is SplashElement.Image -> (element.width * widthPx).toInt().coerceAtLeast(1)
            is SplashElement.Text -> (element.width * widthPx).toInt().coerceAtLeast(1)
            is SplashElement.Progress -> (element.width * widthPx).toInt().coerceAtLeast(1)
            is SplashElement.Status -> FrameLayout.LayoutParams.WRAP_CONTENT
        }
        val explicitHeight: Int = when (element) {
            is SplashElement.Image -> (element.height * heightPx).toInt().coerceAtLeast(1)
            is SplashElement.Text -> FrameLayout.LayoutParams.WRAP_CONTENT
            is SplashElement.Progress -> (element.height * heightPx).toInt().coerceAtLeast(1)
            is SplashElement.Status -> FrameLayout.LayoutParams.WRAP_CONTENT
        }

        // Wrap-content sizes are measured first so the element can be centered
        // on its (x, y) point exactly like the fixed-size ones.
        view.measure(
            if (explicitWidth >= 0) {
                View.MeasureSpec.makeMeasureSpec(explicitWidth, View.MeasureSpec.EXACTLY)
            } else {
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            },
            if (explicitHeight >= 0) {
                View.MeasureSpec.makeMeasureSpec(explicitHeight, View.MeasureSpec.EXACTLY)
            } else {
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            }
        )
        val resolvedWidth = if (explicitWidth >= 0) explicitWidth else view.measuredWidth.coerceAtLeast(1)
        val resolvedHeight = if (explicitHeight >= 0) explicitHeight else view.measuredHeight.coerceAtLeast(1)

        val params = FrameLayout.LayoutParams(explicitWidth, explicitHeight)
        params.leftMargin = (element.x * widthPx - resolvedWidth / 2f).toInt()
        params.topMargin = (element.y * heightPx - resolvedHeight / 2f).toInt()
        view.layoutParams = params
        view.alpha = element.opacity.coerceIn(0f, 1f)
        view.rotation = element.rotation
        return view
    }

    private fun scaleType(scale: String): ImageView.ScaleType = when (scale) {
        SplashSpec.SCALE_FILL -> ImageView.ScaleType.CENTER_CROP
        SplashSpec.SCALE_STRETCH -> ImageView.ScaleType.FIT_XY
        else -> ImageView.ScaleType.FIT_CENTER
    }

    fun parseColor(color: String?, fallback: String): Int = try {
        Color.parseColor(color ?: fallback)
    } catch (e: Exception) {
        try {
            Color.parseColor(fallback)
        } catch (e2: Exception) {
            Color.BLACK
        }
    }
}
