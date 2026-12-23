package org.catrobat.catroid.ui.dialog

import android.app.Dialog
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import org.catrobat.catroid.apkbuild.SplashElement
import org.catrobat.catroid.apkbuild.SplashRenderer
import org.catrobat.catroid.apkbuild.SplashSpec
import java.io.File

/**
 * Layered editor for the loading screen of an exported app.
 *
 * The preview on top is the real [SplashRenderer] output, so what is built here
 * is exactly what the exported app shows. Elements are selected in the layer
 * list and dragged in the preview; the property sheet below edits the selected
 * layer (or the background when nothing is selected).
 */
class SplashEditorDialog(
    private val context: Context,
    private val imageDir: File,
    initialSpec: SplashSpec,
    private val landscapePreview: Boolean,
    private val appName: String,
    private val pickImage: (((File) -> Unit)) -> Unit,
    private val onSaved: (SplashSpec) -> Unit
) {

    private var spec: SplashSpec = initialSpec.deepCopy()
    private var selectedIndex: Int = -1

    private lateinit var dialog: Dialog
    private lateinit var previewBox: FrameLayout
    private lateinit var layerList: LinearLayout
    private lateinit var props: LinearLayout
    private lateinit var mainScrollView: ScrollView

    private var previewWidthPx = 0
    private var previewHeightPx = 0

    fun show() {
        dialog = Dialog(context)
        dialog.setContentView(buildContent())
        dialog.show()
        // A fixed, mostly-fullscreen window: the dialog has its own scrollbar,
        // so the Save button and the property sheet can always be reached.
        val screenHeight = context.resources.displayMetrics.heightPixels
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (screenHeight * 0.93f).toInt().coerceAtLeast(dp(400))
        )
        renderPreview()
        rebuildLayers()
        rebuildProps()
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private fun buildContent(): View {
        val root = LinearLayout(context)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(12), dp(16), dp(12))

        val title = TextView(context)
        title.text = "Loading screen editor"
        title.textSize = 20f
        title.setTextColor(Color.WHITE)
        root.addView(title)

        val hint = TextView(context)
        hint.text = "Select a layer below, drag it in the preview to position it."
        hint.textSize = 13f
        hint.setTextColor(Color.LTGRAY)
        root.addView(hint)

        // Preview: a scaled-down but faithful render of the real splash.
        previewBox = FrameLayout(context)
        val screenWidth = context.resources.displayMetrics.widthPixels
        previewWidthPx = (screenWidth * 0.92f).toInt()
        previewHeightPx =
            if (landscapePreview) previewWidthPx * 9 / 16 else previewWidthPx * 16 / 9
        val previewParams = LinearLayout.LayoutParams(previewWidthPx, previewHeightPx)
        previewParams.gravity = Gravity.CENTER_HORIZONTAL
        previewParams.topMargin = dp(10)
        previewParams.bottomMargin = dp(10)
        previewBox.layoutParams = previewParams
        previewBox.setBackgroundColor(Color.DKGRAY)
        root.addView(previewBox)

        // Add-layer buttons.
        val addRow = LinearLayout(context)
        addRow.orientation = LinearLayout.HORIZONTAL
        addRow.addView(smallButton("+ Text") { addElement(SplashElement.Text(text = appName)) })
        addRow.addView(smallButton("+ Image") { addElement(SplashElement.Image()) })
        addRow.addView(smallButton("+ Icon") {
            addElement(SplashElement.Image(isIcon = true, width = 0.2f, height = 0.2f))
        })
        addRow.addView(smallButton("+ Progress") { addElement(SplashElement.Progress()) })
        addRow.addView(smallButton("+ Status") { addElement(SplashElement.Status()) })
        root.addView(addRow)

        val layerTitle = TextView(context)
        layerTitle.text = "Layers (top layer first in the list)"
        layerTitle.textSize = 13f
        layerTitle.setTextColor(Color.LTGRAY)
        root.addView(layerTitle)

        // Everything that grows (layers, properties) lives in ONE scrollbar,
        // with the buttons in a fixed footer below it.
        mainScrollView = ScrollView(context)
        val mainColumn = LinearLayout(context)
        mainColumn.orientation = LinearLayout.VERTICAL
        mainScrollView.addView(mainColumn)

        layerList = LinearLayout(context)
        layerList.orientation = LinearLayout.VERTICAL
        mainColumn.addView(layerList)

        val propsTitle = TextView(context)
        propsTitle.text = "Properties"
        propsTitle.textSize = 16f
        propsTitle.setTextColor(Color.WHITE)
        mainColumn.addView(propsTitle)

        props = LinearLayout(context)
        props.orientation = LinearLayout.VERTICAL
        mainColumn.addView(props)

        val scrollParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
        root.addView(mainScrollView, scrollParams)

        val bottom = LinearLayout(context)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.END
        bottom.addView(smallButton("Reset") {
            spec = SplashSpec.default(appName)
            selectedIndex = -1
            renderPreview()
            rebuildLayers()
            rebuildProps()
        })
        bottom.addView(smallButton("Cancel") { dialog.dismiss() })
        bottom.addView(smallButton("Save") {
            onSaved(spec)
            dialog.dismiss()
        })
        root.addView(bottom)

        return root
    }

    /** Scrolls the content scrollbar down to the property sheet. */
    private fun scrollToProperties() {
        if (!::mainScrollView.isInitialized) return
        mainScrollView.post {
            mainScrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun smallButton(label: String, onClick: () -> Unit): Button {
        val button = Button(context)
        button.text = label
        button.setPadding(dp(6), dp(2), dp(6), dp(2))
        button.minimumWidth = 0
        button.minimumHeight = 0
        button.isAllCaps = false
        button.setOnClickListener { onClick() }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.setMargins(dp(3), dp(3), dp(3), dp(3))
        button.layoutParams = params
        return button
    }

    // ---------------------------------------------------------------- preview

    private fun renderPreview() {
        previewBox.removeAllViews()
        val imageCache = HashMap<String, android.graphics.Bitmap?>()
        val root = SplashRenderer.render(context, spec, previewWidthPx, previewHeightPx) { name ->
            imageCache.getOrPut(name) {
                try {
                    BitmapFactory.decodeFile(File(imageDir, name).absolutePath)
                } catch (e: Exception) {
                    null
                }
            }
        }
        previewBox.addView(root)

        // Dragging the preview moves the selected layer.
        var lastX = 0f
        var lastY = 0f
        root.setOnTouchListener { view, event ->
            val index = selectedIndex
            if (index < 0 || index >= spec.elements.size) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    lastX = event.rawX
                    lastY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val element = spec.elements[index]
                    element.x = (element.x + (event.rawX - lastX) / previewWidthPx).coerceIn(0f, 1f)
                    element.y = (element.y + (event.rawY - lastY) / previewHeightPx).coerceIn(0f, 1f)
                    lastX = event.rawX
                    lastY = event.rawY
                    renderPreview()
                    true
                }
                else -> false
            }
        }
    }

    private fun addElement(element: SplashElement) {
        spec.elements.add(element)
        selectedIndex = spec.elements.size - 1
        renderPreview()
        rebuildLayers()
        rebuildProps()
        scrollToProperties()
    }

    // ------------------------------------------------------------ layer list

    private fun rebuildLayers() {
        layerList.removeAllViews()

        val backgroundRow = layerListRow("Background", -1)
        layerList.addView(backgroundRow)

        for (index in spec.elements.indices.reversed()) {
            layerList.addView(layerListRow(layerLabel(spec.elements[index]), index))
        }
    }

    private fun layerLabel(element: SplashElement): String = when (element) {
        is SplashElement.Image -> if (element.isIcon) "Image: app icon" else "Image: ${element.name ?: "none"}"
        is SplashElement.Text -> "Text: \"${element.text.take(18)}\""
        is SplashElement.Progress -> "Progress bar"
        is SplashElement.Status -> "Status text"
    }

    private fun layerListRow(label: String, index: Int): View {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        val name = TextView(context)
        name.text = label
        name.textSize = 14f
        name.setTextColor(if (index == selectedIndex) Color.CYAN else Color.WHITE)
        name.setPadding(dp(6), dp(6), dp(6), dp(6))
        val nameParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        name.layoutParams = nameParams
        name.setOnClickListener {
            selectedIndex = index
            rebuildLayers()
            rebuildProps()
            scrollToProperties()
        }
        row.addView(name)

        if (index >= 0) {
            row.addView(smallButton("↑") {
                if (index < spec.elements.size - 1) {
                    val element = spec.elements.removeAt(index)
                    spec.elements.add(index + 1, element)
                    if (selectedIndex == index) selectedIndex = index + 1
                    renderPreview()
                    rebuildLayers()
                }
            })
            row.addView(smallButton("↓") {
                if (index > 0) {
                    val element = spec.elements.removeAt(index)
                    spec.elements.add(index - 1, element)
                    if (selectedIndex == index) selectedIndex = index - 1
                    renderPreview()
                    rebuildLayers()
                }
            })
            row.addView(smallButton("✕") {
                spec.elements.removeAt(index)
                selectedIndex = -1
                renderPreview()
                rebuildLayers()
                rebuildProps()
            })
        }
        return row
    }

    // ----------------------------------------------------------- properties

    private fun rebuildProps() {
        props.removeAllViews()
        val element = spec.elements.getOrNull(selectedIndex)
        if (element == null) {
            rebuildBackgroundProps()
            return
        }

        props.addView(propTitle("Layer ${selectedIndex + 1}: ${layerLabel(element)}"))
        props.addView(propRow("X", seek(0, 100, (element.x * 100).toInt(), "%") {
            element.x = it / 100f
            renderPreview()
        }))
        props.addView(propRow("Y", seek(0, 100, (element.y * 100).toInt(), "%") {
            element.y = it / 100f
            renderPreview()
        }))
        props.addView(propRow("Rotation", seek(0, 360, (element.rotation + 180).toInt(), "°") {
            element.rotation = it - 180f
            renderPreview()
        }))
        props.addView(propRow("Opacity", seek(0, 100, (element.opacity * 100).toInt(), "%") {
            element.opacity = it / 100f
            renderPreview()
        }))

        when (element) {
            is SplashElement.Text -> {
                props.addView(label("Text"))
                props.addView(editField(element.text) {
                    element.text = it
                    renderPreview()
                    rebuildLayers()
                })
                props.addView(propRow("Size", seek(5, 200, (element.size * 10).toInt(), "") { value ->
                    element.size = value / 10f
                    renderPreview()
                }))
                props.addView(colorRow("Color", element.color) {
                    element.color = it
                    renderPreview()
                })
                props.addView(propRow("Font", spinner(SplashSpec.FONTS, element.font) {
                    element.font = it
                    renderPreview()
                }))
                props.addView(propRow("Align", spinner(SplashSpec.ALIGNMENTS, element.align) {
                    element.align = it
                    renderPreview()
                }))
                props.addView(propRow("Width", seek(5, 100, (element.width * 100).toInt(), "%") {
                    element.width = it / 100f
                    renderPreview()
                }))
                props.addView(propRow("Bold", switch(element.bold) {
                    element.bold = it
                    renderPreview()
                }))
                props.addView(propRow("Italic", switch(element.italic) {
                    element.italic = it
                    renderPreview()
                }))
            }
            is SplashElement.Image -> {
                props.addView(propRow("Source", spinner(listOf("App icon", "Image file"), if (element.isIcon) "App icon" else "Image file") { value ->
                    element.isIcon = value == "App icon"
                    renderPreview()
                    rebuildLayers()
                }))
                if (!element.isIcon) {
                    props.addView(smallButton("Choose image…") {
                        pickImage { file ->
                            element.name = file.name
                            renderPreview()
                            rebuildLayers()
                        }
                    })
                }
                props.addView(propRow("Scale", spinner(SplashSpec.SCALES, element.scale) {
                    element.scale = it
                    renderPreview()
                }))
                props.addView(propRow("Width", seek(2, 100, (element.width * 100).toInt(), "%") {
                    element.width = it / 100f
                    renderPreview()
                }))
                props.addView(propRow("Height", seek(2, 100, (element.height * 100).toInt(), "%") {
                    element.height = it / 100f
                    renderPreview()
                }))
            }
            is SplashElement.Progress -> {
                props.addView(colorRow("Color", element.color) {
                    element.color = it
                    renderPreview()
                })
                props.addView(propRow("Width", seek(5, 100, (element.width * 100).toInt(), "%") {
                    element.width = it / 100f
                    renderPreview()
                }))
                props.addView(propRow("Height", seek(1, 50, (element.height * 1000).toInt(), "") { value ->
                    element.height = value / 1000f
                    renderPreview()
                }))
            }
            is SplashElement.Status -> {
                props.addView(propRow("Size", seek(5, 100, (element.size * 10).toInt(), "") { value ->
                    element.size = value / 10f
                    renderPreview()
                }))
                props.addView(colorRow("Color", element.color) {
                    element.color = it
                    renderPreview()
                })
            }
        }
    }

    private fun rebuildBackgroundProps() {
        props.addView(propTitle("Background (no layer selected)"))
        props.addView(colorRow("Color", spec.backgroundColor) {
            spec.backgroundColor = it
            renderPreview()
        })
        props.addView(propRow("Image scale", spinner(SplashSpec.SCALES, spec.backgroundScale) {
            spec.backgroundScale = it
            renderPreview()
        }))
        props.addView(smallButton("Choose background image…") {
            pickImage { file ->
                spec.backgroundImageName = file.name
                renderPreview()
            }
        })
        props.addView(smallButton("Remove background image") {
            spec.backgroundImageName = null
            renderPreview()
        })
        props.addView(label("Tip: select a layer in the list above to edit it."))
    }

    // ------------------------------------------------------------- controls

    private fun propTitle(text: String): View {
        val view = TextView(context)
        view.text = text
        view.textSize = 14f
        view.setTextColor(Color.CYAN)
        view.setPadding(dp(4), dp(10), dp(4), dp(4))
        return view
    }

    private fun label(text: String): View {
        val view = TextView(context)
        view.text = text
        view.textSize = 13f
        view.setTextColor(Color.LTGRAY)
        view.setPadding(dp(4), dp(4), dp(4), dp(0))
        return view
    }

    private fun propRow(name: String, control: View): View {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(context)
        title.text = name
        title.textSize = 13f
        title.setTextColor(Color.WHITE)
        val titleParams = LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT)
        title.layoutParams = titleParams
        row.addView(title)
        row.addView(control, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun editField(value: String, onChange: (String) -> Unit): View {
        val field = EditText(context)
        field.setText(value)
        field.setSingleLine(true)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                onChange(s?.toString() ?: "")
            }
        })
        return field
    }

    private fun seek(min: Int, max: Int, value: Int, suffix: String, onChange: (Int) -> Unit): View {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL

        val bar = SeekBar(context)
        bar.max = max - min
        bar.progress = (value - min).coerceIn(0, max - min)
        val readout = TextView(context)
        readout.text = "$value$suffix"
        readout.textSize = 12f
        readout.setTextColor(Color.LTGRAY)
        val readoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
        readout.layoutParams = readoutParams
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val actual = progress + min
                readout.text = "$actual$suffix"
                onChange(actual)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        row.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(readout)
        return row
    }

    private fun spinner(options: List<String>, selected: String, onChange: (String) -> Unit): View {
        val spinner = Spinner(context)
        spinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
        val index = options.indexOf(selected)
        spinner.setSelection(if (index >= 0) index else 0)
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                onChange(options[position])
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        return spinner
    }

    private fun switch(checked: Boolean, onChange: (Boolean) -> Unit): View {
        val toggle = android.widget.Switch(context)
        toggle.isChecked = checked
        toggle.setOnCheckedChangeListener { _, value -> onChange(value) }
        return toggle
    }

    private val colorSwatches = listOf(
        "#FFFFFF", "#000000", "#FF4444", "#FF9800", "#FFEB3B", "#4CAF50",
        "#00BCD4", "#2196F3", "#9C27B0", "#E91E63", "#795548", "#607D8B"
    )

    private fun colorRow(name: String, value: String, onChange: (String) -> Unit): View {
        val column = LinearLayout(context)
        column.orientation = LinearLayout.VERTICAL
        column.addView(propRow(name, editField(value) { text ->
            if (text.matches(Regex("^#[0-9A-Fa-f]{6}$"))) {
                onChange(text)
            }
        }))
        val swatches = LinearLayout(context)
        swatches.orientation = LinearLayout.HORIZONTAL
        val scroll = HorizontalScrollView(context)
        for (swatch in colorSwatches) {
            val view = View(context)
            view.setBackgroundColor(SplashRenderer.parseColor(swatch, "#888888"))
            val params = LinearLayout.LayoutParams(dp(34), dp(26))
            params.setMargins(dp(3), dp(2), dp(3), dp(2))
            view.layoutParams = params
            view.setOnClickListener { onChange(swatch) }
            swatches.addView(view)
        }
        scroll.addView(swatches)
        column.addView(scroll)
        return column
    }
}
