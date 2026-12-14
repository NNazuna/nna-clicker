package com.nnazuna.nnaclicker

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Recovery for one recording: rules ("if this shows up, tap it / go to a label") that run when an
 * image step would stop playback, and how many times to restart the loop when nothing helps.
 */
class RecoveryActivity : Activity() {

    companion object {
        const val EXTRA_ID = "id"
    }

    private lateinit var storage: Storage
    private lateinit var rec: Recording
    private lateinit var k: Kit
    private val p get() = k.p
    private lateinit var listBox: LinearLayout
    private lateinit var retriesValue: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = Storage(this)
        k = Kit(this)
        Ui.styleWindow(this, p)
        if (storage.get(intent.getStringExtra(EXTRA_ID)) == null) { finish(); return }
        build()
    }

    override fun onResume() {
        super.onResume()
        // Reload: the rule screen saves the recording on its own.
        rec = storage.get(intent.getStringExtra(EXTRA_ID)) ?: run { finish(); return }
        render()
    }

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(k.dp(12f), k.dp(16f), k.dp(16f), k.dp(40f))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(k.icon(Icon.BACK, p.ink, 26f).apply {
            minimumWidth = k.dp(44f); minimumHeight = k.dp(44f)
            background = k.ripple(null, k.dp(22f).toFloat())
            setOnClickListener { finish() }
        })
        top.addView(k.text("Recovery", 22f, 2).apply { setPadding(k.dp(6f), 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)
        root.addView(k.text(
            "When an image step can't find its image and would stop playback, these run instead. " +
                "Use them for popups, lost connections, or a different screen than usual.",
            14f, 0, p.muted,
        ).apply { setPadding(k.dp(8f), k.dp(4f), k.dp(8f), k.dp(12f)) })

        root.addView(k.sectionHeader("If one of these is on screen"))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)
        root.addView(k.pillButton("+  Add rule", p.play) { addRule() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = k.dp(12f) })

        root.addView(k.sectionHeader("If nothing helps"))
        val g = k.group()
        k.valueRow("Restart the loop", "Start the current loop again before stopping. 0 = stop right away") {
            Ui.numberDialog(this, p, "Restart the loop (times)", rec.retries.toString(), false,
                "0–${Recording.MAX_RETRIES}. Counts again from zero on every new loop.") { v ->
                v.toIntOrNull()?.let { rec.retries = it; storage.save(rec); render() }
            }
        }.let { (row, v) -> retriesValue = v; g.addView(row) }
        root.addView(g)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(p.bg)
            addView(root)
        })
    }

    private fun render() {
        retriesValue.text = if (rec.retries == 0) L.t("Off") else L.t("{} times", rec.retries)
        listBox.removeAllViews()
        if (rec.recovery.isEmpty()) {
            listBox.addView(k.text(
                "No rules yet. Take a screenshot of the popup or screen that interrupts playback " +
                    "with the camera button on the floating panel, then add a rule from it.",
                14.5f, 0, p.muted,
            ).apply { setPadding(k.dp(8f), k.dp(4f), k.dp(8f), k.dp(4f)) })
            return
        }
        rec.recovery.forEachIndexed { i, s ->
            listBox.addView(ruleView(i, s), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = k.dp(8f) })
        }
    }

    private fun ruleView(i: Int, s: ImageStep): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = k.ripple(k.rounded(p.surface, 14f, if (s.ready) null else p.warn), k.dp(14f).toFloat())
            setPadding(k.dp(12f), k.dp(10f), k.dp(4f), k.dp(10f))
            setOnClickListener { openRule(i) }
        }
        val thumb = templateBitmap(s)
        if (thumb != null) {
            row.addView(ImageView(this).apply {
                setImageBitmap(thumb)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = k.rounded(p.bg, 8f)
                clipToOutline = true
            }, LinearLayout.LayoutParams(k.dp(52f), k.dp(40f)).apply { rightMargin = k.dp(12f) })
        } else {
            row.addView(k.icon(Icon.IMAGE, p.warn, 22f), LinearLayout.LayoutParams(k.dp(52f), k.dp(40f)).apply { rightMargin = k.dp(12f) })
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val what = if (s.colorOnly) "color" else "image"
        col.addView(k.text(if (s.action == ImageStep.ACTION_TAP) "Tap the $what" else "If the $what shows", 16f, 2))
        val then = s.foundGoto?.let { "then go to ${rec.labelName(it) ?: "?"}" } ?: "then retry the step"
        col.addView(k.text(if (s.ready) then else "Tap to choose the area", 13f, if (s.ready) 0 else 1,
            if (s.ready) p.muted else p.warn).apply { setPadding(0, k.dp(3f), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(k.icon(Icon.TRASH, p.muted, 22f).apply {
            minimumWidth = k.dp(44f); minimumHeight = k.dp(44f)
            scaleType = ImageView.ScaleType.CENTER
            background = k.ripple(null, k.dp(22f).toFloat())
            setOnClickListener { confirmDelete(i) }
        })
        return row
    }

    private fun confirmDelete(i: Int) {
        TBuilder(this, Ui.dialogTheme(p))
            .setTitle("Delete this rule?")
            .setPositiveButton("Delete") { _, _ ->
                if (i in rec.recovery.indices) {
                    rec.recovery.removeAt(i)
                    storage.save(rec)
                    render()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addRule() {
        SnapPicker.show(this, k, storage, "Add rule from") { file ->
            // Popups can show up anywhere, so search the whole screen and tap by default.
            rec.recovery.add(ImageStep(0, file.name, action = ImageStep.ACTION_TAP, anywhere = true, timeoutMs = 0))
            storage.save(rec)
            openRule(rec.recovery.size - 1)
        }
    }

    private fun openRule(i: Int) {
        startActivity(
            Intent(this, ImageStepActivity::class.java)
                .putExtra(ImageStepActivity.EXTRA_REC, rec.id)
                .putExtra(ImageStepActivity.EXTRA_INDEX, i)
                .putExtra(ImageStepActivity.EXTRA_RECOVERY, true)
        )
    }
}
