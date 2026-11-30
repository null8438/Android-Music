package com.simplemusic.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts

/**
 * 設定画面。メイン画面から一段挟むことで誤操作を防ぐ。
 * フォルダ変更・再読み込みは確認ダイアログを出す。
 */
class SettingsActivity : BaseActivity() {

    private lateinit var container: LinearLayout

    private val pickFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Library.setTree(this, uri)
                build()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(themeColor(R.attr.appBg))
        }
        // 上部バー
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * dp).toInt(), 0, 0, 0)
            minimumHeight = (64 * dp).toInt()
        }
        bar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            contentDescription = getString(R.string.back)
            setBackgroundResource(selectableBorderless())
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()))
        bar.addView(TextView(this).apply {
            setText(R.string.settings)
            setTextColor(themeColor(R.attr.appText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((8 * dp).toInt(), 0, 0, 0)
        })
        root.addView(bar)

        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, (32 * dp).toInt())
        }
        root.addView(ScrollView(this).apply { addView(container) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        build()
    }

    private fun selectableBorderless(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return tv.resourceId
    }

    private fun selectable(): Int {
        val tv = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return tv.resourceId
    }

    private fun folderLabel(): String {
        val tree = Library.getTree(this) ?: return getString(R.string.set_folder_none)
        return runCatching {
            Uri.decode(DocumentsContract.getTreeDocumentId(tree)).replace("primary:", "内部ストレージ/")
        }.getOrDefault(tree.toString())
    }

    private fun build() {
        container.removeAllViews()

        section(R.string.set_library)
        row(getString(R.string.set_folder), folderLabel()) {
            confirm(R.string.set_folder_confirm) { pickFolder.launch(Library.getTree(this)) }
        }
        row(getString(R.string.set_exts), Library.getExtText(this)) { showExtDialog() }
        row(getString(R.string.set_reload), getString(R.string.set_reload_sub)) {
            confirm(R.string.set_reload_confirm) {
                AppSettings.requestReload(this)
                finish()
            }
        }

        section(R.string.set_display)
        choiceRow(R.string.set_display_size, AppSettings.DISPLAY, AppSettings.SIZE_LABELS)
        choiceRow(R.string.set_font_size, AppSettings.FONT, AppSettings.SIZE_LABELS)
        choiceRow(R.string.set_grid, AppSettings.GRID, AppSettings.GRID_LABELS)
        choiceRow(R.string.set_accent, AppSettings.ACCENT, AppSettings.ACCENT_LABELS, AppSettings.ACCENT_COLORS)
        choiceRow(R.string.set_bg, AppSettings.BG, AppSettings.BG_LABELS, AppSettings.BG_COLORS)
    }

    private fun section(title: Int) {
        container.addView(TextView(this).apply {
            setText(title)
            setTextColor(themeColor(R.attr.appAccent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((20 * dp).toInt(), (24 * dp).toInt(), (20 * dp).toInt(), (8 * dp).toInt())
        })
    }

    private fun row(title: String, value: String, swatch: Int? = null, onClick: () -> Unit) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (64 * dp).toInt()
            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            setBackgroundResource(selectable())
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            setTextColor(themeColor(R.attr.appText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        })
        texts.addView(TextView(this).apply {
            text = value
            setTextColor(themeColor(R.attr.appText2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 2
        })
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (swatch != null) {
            r.addView(View(this).apply { background = dot(swatch) },
                LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt()).apply { marginEnd = (8 * dp).toInt() })
        }
        r.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
            alpha = 0.6f
        })
        container.addView(r)
    }

    private fun dot(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke((1 * dp).toInt(), 0x88808080.toInt())
    }

    /** 選択肢から選ぶ設定。選ぶと画面を作り直して反映 */
    private fun choiceRow(title: Int, key: String, labels: Array<String>, colors: IntArray? = null) {
        val cur = AppSettings.get(this, key).coerceIn(labels.indices)
        row(getString(title), labels[cur], colors?.get(cur)) {
            val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_single_choice, labels) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    if (colors != null) {
                        v.setCompoundDrawablesRelativeWithIntrinsicBounds(
                            dot(colors[position]).apply { setSize((20 * dp).toInt(), (20 * dp).toInt()) },
                            null, v.compoundDrawablesRelative[2], null
                        )
                        v.compoundDrawablePadding = (16 * dp).toInt()
                    }
                    return v
                }
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(adapter, cur) { d, which ->
                    d.dismiss()
                    if (which != cur) {
                        AppSettings.set(this, key, which)
                        recreate()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun confirm(message: Int, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(R.string.ok) { _, _ -> action() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showExtDialog() {
        val pad = (20 * dp).toInt()
        val edit = EditText(this).apply {
            setText(Library.getExtText(this@SettingsActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(edit)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.ext_dialog_title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                Library.setExtText(this, Library.parseExts(edit.text.toString()).joinToString(","))
                build()
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                Library.setExtText(this, Library.DEFAULT_EXTS)
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
