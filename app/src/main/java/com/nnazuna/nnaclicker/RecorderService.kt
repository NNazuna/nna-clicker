package com.nnazuna.nnaclicker

import android.accessibilityservice.AccessibilityService
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class RecorderService : AccessibilityService() {

    companion object {
        var instance: RecorderService? = null
            private set

        /** Dipanggil saat daftar rekaman / status berubah (supaya MainActivity bisa refresh). */
        var onChanged: (() -> Unit)? = null
    }

    enum class State { IDLE, RECORDING, PLAYING }

    private val COLOR_REC = OverlayPalette.REC
    private val COLOR_PLAY = OverlayPalette.PLAY

    internal val quickTap = QuickTapPicker(this)
    internal val multiTap = MultiTargetPicker(this)
    internal val setupList = SetupListOverlay(this)
    private val runPill = RunPill(this)
    private val notice = NoticeOverlay(this)

    var state = State.IDLE
        private set

    internal lateinit var wm: WindowManager
    internal lateinit var storage: Storage
    internal val handler = Handler(Looper.getMainLooper())

    // Panel mengambang
    internal var panel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private lateinit var btnRecord: ImageView
    private lateinit var btnPlay: ImageView
    private lateinit var btnPause: ImageView
    private lateinit var btnSnap: ImageView
    private lateinit var btnApp: ImageView
    private lateinit var btnClose: ImageView
    private lateinit var statusBox: LinearLayout
    private lateinit var statusDot: View
    private lateinit var status: TextView
    private var pulse: ObjectAnimator? = null
    private lateinit var handle: ImageView
    /** Panel shrunk to a small bubble. */
    private var minimized = false
    /** Recording list opened from the panel. */
    private var menuView: View? = null
    private var dimView: View? = null
    private var playStartedAt = 0L
    /** Playback position shown on the panel. */
    private var playLoopNow = 1
    private var playStepNow = -1
    private var playTotal = 0
    private var paused = false
    /** Options and recording of the current playback. */
    private var playLoops = 1
    private var playMaxMin = 0
    private var playingRec: Recording? = null

    // Perekaman
    private var capture: CaptureView? = null
    private var captureParams: WindowManager.LayoutParams? = null
    private var recordStart = 0L
    private val recorded = mutableListOf<RecGesture>()
    /** Image steps marked with the camera button while recording (cropped later in the editor). */
    private val recordedImages = mutableListOf<ImageStep>()
    private var snapping = false
    /** Mode rekam/putar yang sedang berjalan memakai Shizuku. */
    private var shizukuActive = false

    // Pemutaran (mode aksesibilitas)
    private var player: Player? = null

    private val ticker = object : Runnable {
        override fun run() {
            when (state) {
                State.RECORDING -> {
                    val sec = (SystemClock.uptimeMillis() - recordStart) / 1000
                    val count = if (shizukuActive) {
                        try { ShizukuBridge.backend?.recordCount() ?: 0 } catch (e: Exception) { 0 }
                    } else recorded.size
                    status.text = String.format(Locale.US, "%02d:%02d   %d", sec / 60, sec % 60, count)
                    handler.postDelayed(this, 500)
                }
                State.PLAYING -> if (shizukuActive) {
                    val loop = try { ShizukuBridge.backend?.playLoop() ?: -1 } catch (e: Exception) { -1 }
                    if (loop < 0) {
                        val err = try { ShizukuBridge.backend?.lastError() ?: "" } catch (e: Exception) { "" }
                        finishPlaying(err.ifEmpty { null })
                    } else {
                        val stepNow = try { ShizukuBridge.backend?.playStep() ?: -1 } catch (e: Exception) { -1 }
                        playLoopNow = loop
                        playStepNow = stepNow
                        status.text = playText()
                        handler.postDelayed(this, 300)
                    }
                }
                State.IDLE -> {}
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        storage = Storage(this)
        L.load(this)
        ShizukuBridge.init(this)
        if (storage.useShizuku) ShizukuBridge.connect()
        showPanel()
        onChanged?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    /** Volume Bawah = berhenti merekam / memutar, tanpa perlu menyentuh layar. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (multiTap.isOpen && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) multiTap.removeMultiPicker(restorePanel = true)
            return true
        }
        if (quickTap.isOpen && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) quickTap.removePicker(restorePanel = true)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && state != State.IDLE) {
            if (event.action == KeyEvent.ACTION_DOWN) handler.post { stopAll() }
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        if (instance == null) return
        stopAll()
        quickTap.removePicker(restorePanel = false)
        multiTap.removeMultiPicker(restorePanel = false)
        setupList.closeSetupList()
        multiTap.removeMultiGhost()
        runPill.removeRunPill()
        removeCapture()
        hidePanel()
        instance = null
        onChanged?.invoke()
    }

    // ---------- util ----------

    internal fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    internal fun overlayParams(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    internal fun screenSize(): Point {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            val p = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(p)
            p
        }
    }

    private fun rotation(): Int {
        val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        return dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0
    }

    internal fun toast(msg: String) = LToast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun useShizukuNow(): Boolean = storage.useShizuku && ShizukuBridge.isConnected

    // ---------- panel mengambang ----------

    val isPanelShown: Boolean get() = panel != null

    /** Top left corner of the panel (its last or default spot when hidden). */
    internal fun panelPosition(): Point = panelParams?.let { Point(it.x, it.y) } ?: Point(dp(12f), dp(160f))

    /** Entry point from the main screen: place numbered targets over any app. */
    fun startMultiTarget() = multiTap.startMultiTap()

    /** Entry point from the main screen: open the saved setup list. */
    fun showSavedSetups() = setupList.showSetupList()

    /** Show the running pill without playing (debug screenshots only). */
    internal fun runPillForDebug(rec: Recording) = runPill.showRunPill(rec)
    internal fun removeRunPillForDebug() = runPill.removeRunPill()

    @SuppressLint("ClickableViewAccessibility")
    fun showPanel() {
        if (panel != null) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(6f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dp(26f).toFloat()
                setColor(0xEB1C2220.toInt())
                setStroke(dp(1f), 0x33FFFFFF)
            }
        }

        fun iconButton(onClick: () -> Unit) = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            minimumWidth = dp(44f)
            minimumHeight = dp(44f)
            background = RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) },
            )
            setOnClickListener { onClick() }
            root.addView(this, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        }

        handle = ImageView(this).apply {
            setImageDrawable(IconDrawable(Icon.GRIP, 0x8CFFFFFF.toInt(), dp(22f)))
            scaleType = ImageView.ScaleType.CENTER
        }
        root.addView(handle, LinearLayout.LayoutParams(dp(30f), dp(44f)))

        btnRecord = iconButton { onRecordPressed() }
        btnPlay = iconButton { onPlayPressed() }
        btnPause = iconButton { togglePause() }
        btnSnap = iconButton { snap() }
        btnSnap.setImageDrawable(IconDrawable(Icon.CAMERA, 0xE6FFFFFF.toInt(), dp(22f)))

        // Status: titik merah berdenyut saat merekam + angka waktu/ulangan.
        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), 0, dp(10f), 0)
            visibility = View.GONE
        }
        statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(COLOR_REC) }
        }
        statusBox.addView(statusDot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(8f) })
        status = TextView(this).apply {
            setTextColor(0xFFF1F4F2.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Ui.font(this@RecorderService, 1)
            fontFeatureSettings = "tnum"
        }
        statusBox.addView(status)
        root.addView(statusBox)

        btnApp = iconButton { toggleMenu() }
        btnApp.setImageDrawable(IconDrawable(Icon.LIST, 0xCCFFFFFF.toInt(), dp(22f)))
        btnClose = iconButton { hidePanel() }
        btnClose.setImageDrawable(IconDrawable(Icon.CLOSE, 0x99FFFFFF.toInt(), dp(20f)))

        val params = overlayParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        ).apply {
            x = dp(12f)
            y = dp(160f)
        }

        // Drag the grip to move the panel. Tap the bubble to expand; long-press the grip to shrink.
        var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
        var dragged = false
        val longPress = Runnable { if (!dragged) { setMinimized(!minimized) ; dragged = true } }
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; touchX = e.rawX; touchY = e.rawY
                    dragged = false
                    handler.postDelayed(longPress, 500)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragged && Math.hypot((e.rawX - touchX).toDouble(), (e.rawY - touchY).toDouble()) > dp(8f)) {
                        dragged = true
                        handler.removeCallbacks(longPress)
                        closeMenu()
                    }
                    if (dragged) {
                        params.x = startX + (e.rawX - touchX).toInt()
                        params.y = startY + (e.rawY - touchY).toInt()
                        panel?.let { wm.updateViewLayout(it, params) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    if (!dragged && e.actionMasked == MotionEvent.ACTION_UP && minimized) setMinimized(false)
                }
            }
            true
        }

        panel = root
        panelParams = params
        wm.addView(root, params)
        updatePanel()
        onChanged?.invoke()
        PanelTileService.refresh(this)
    }

    fun hidePanel() {
        notice.remove()
        closeMenu()
        stopAll()
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        onChanged?.invoke()
        PanelTileService.refresh(this)
    }

    /** Panel harus selalu di atas lapisan perekam supaya tombolnya bisa ditekan. */
    internal fun bringPanelToFront() {
        val p = panel ?: return
        val params = panelParams ?: return
        runCatching { wm.removeView(p) }
        wm.addView(p, params)
    }

    /** Area panel di layar (plus margin), untuk membuang sentuhan ke panel dari rekaman Shizuku. */
    private fun panelRect(): Rect? {
        val p = panel ?: return null
        val loc = IntArray(2)
        p.getLocationOnScreen(loc)
        val m = dp(8f)
        return Rect(loc[0] - m, loc[1] - m, loc[0] + p.width + m, loc[1] + p.height + m)
    }

    private fun setIcon(v: ImageView, kind: Icon, color: Int) {
        v.setImageDrawable(IconDrawable(kind, color, dp(24f)))
    }

    private fun updatePanel() {
        if (panel == null) return
        pulse?.cancel()
        statusDot.alpha = 1f
        if (minimized) {
            for (v in listOf(btnRecord, btnPlay, btnPause, btnSnap, btnApp, btnClose, statusBox)) v.visibility = View.GONE
            val color = when (state) {
                State.RECORDING -> COLOR_REC
                State.PLAYING -> COLOR_PLAY
                State.IDLE -> 0xCCFFFFFF.toInt()
            }
            handle.setImageDrawable(IconDrawable(Icon.RECORD, color, dp(26f)))
            handle.layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
            return
        }
        handle.setImageDrawable(IconDrawable(Icon.GRIP, 0x8CFFFFFF.toInt(), dp(22f)))
        handle.layoutParams = LinearLayout.LayoutParams(dp(30f), dp(44f))
        when (state) {
            State.IDLE -> {
                setIcon(btnRecord, Icon.RECORD, COLOR_REC); btnRecord.visibility = View.VISIBLE
                setIcon(btnPlay, Icon.PLAY, COLOR_PLAY); btnPlay.visibility = View.VISIBLE
                btnPause.visibility = View.GONE
                btnSnap.visibility = View.VISIBLE
                btnApp.visibility = View.VISIBLE
                btnClose.visibility = View.VISIBLE
                statusBox.visibility = View.GONE
            }
            State.RECORDING -> {
                setIcon(btnRecord, Icon.STOP, 0xFFFFFFFF.toInt()); btnRecord.visibility = View.VISIBLE
                btnPlay.visibility = View.GONE
                btnPause.visibility = View.GONE
                btnSnap.visibility = View.VISIBLE
                btnApp.visibility = View.GONE
                btnClose.visibility = View.GONE
                statusBox.visibility = View.VISIBLE
                (statusDot.background as GradientDrawable).setColor(COLOR_REC)
                pulse = ObjectAnimator.ofFloat(statusDot, "alpha", 1f, 0.25f).apply {
                    duration = 700
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
            }
            State.PLAYING -> {
                btnRecord.visibility = View.GONE
                btnSnap.visibility = View.GONE
                setIcon(btnPlay, Icon.STOP, 0xFFFFFFFF.toInt()); btnPlay.visibility = View.VISIBLE
                setIcon(btnPause, if (paused) Icon.PLAY else Icon.PAUSE, if (paused) COLOR_PLAY else 0xFFFFFFFF.toInt())
                btnPause.visibility = View.VISIBLE
                btnApp.visibility = View.GONE
                btnClose.visibility = View.GONE
                statusBox.visibility = View.VISIBLE
                (statusDot.background as GradientDrawable).setColor(if (paused) 0xFFF2B33D.toInt() else COLOR_PLAY)
            }
        }
    }

    /** Pause or resume playback from the panel. A gesture that already started still finishes. */
    private fun togglePause() {
        if (state != State.PLAYING) return
        paused = !paused
        if (shizukuActive) {
            try { ShizukuBridge.backend?.setPaused(paused) } catch (_: Exception) {}
        } else {
            player?.paused = paused
        }
        // The auto stop timer doesn't count paused time.
        if (paused) {
            handler.removeCallbacks(limitStop)
            pausedAt = SystemClock.uptimeMillis()
        } else if (playMaxMin > 0) {
            limitLeft -= pausedAt - limitFrom
            limitFrom = SystemClock.uptimeMillis()
            handler.postDelayed(limitStop, limitLeft.coerceAtLeast(0))
        }
        status.text = playText()
        updatePanel()
    }

    private var pausedAt = 0L
    /** Auto stop: time left (ms) as of [limitFrom]. */
    private var limitLeft = 0L
    private var limitFrom = 0L

    private fun setMinimized(on: Boolean) {
        minimized = on
        closeMenu()
        updatePanel()
    }

    // ---------- recording list on the panel ----------

    private fun toggleMenu() {
        if (menuView != null) closeMenu() else openMenu()
    }

    internal fun closeMenu() {
        menuView?.let { runCatching { wm.removeView(it) } }
        menuView = null
    }

    @SuppressLint("ClickableViewAccessibility")
    internal fun openMenu() {
        val anchor = panel ?: return
        val anchorParams = panelParams ?: return
        val recs = storage.list()
        val selected = storage.selected()?.id

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6f), dp(8f), dp(6f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(0xFF1C2220.toInt())
                setStroke(dp(1f), 0x33FFFFFF)
            }
        }
        fun row(label: String, color: Int, bold: Boolean, onClick: (() -> Unit)?) = TextView(this).apply {
            text = L.t(label)
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Ui.font(this@RecorderService, if (bold) 2 else 1)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            if (onClick != null) {
                background = RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF), null,
                    GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor(0xFFFFFFFF.toInt()) },
                )
                setOnClickListener { onClick() }
            }
        }

        box.addView(row("Recordings", 0x99FFFFFF.toInt(), false, null).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(12f), dp(2f), dp(12f), dp(4f))
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (recs.isEmpty()) list.addView(row("No recordings yet", 0x99FFFFFF.toInt(), false, null))
        for (r in recs) {
            val on = r.id == selected
            list.addView(row(r.name, if (on) COLOR_PLAY else 0xFFF1F4F2.toInt(), on) {
                storage.selectedId = r.id
                closeMenu()
                toast("Selected: ${r.name}")
                onChanged?.invoke()
            }.apply {
                // A drawn check mark for the selected one; others keep the same indent.
                val mark = if (on) IconDrawable(Icon.CHECK, COLOR_PLAY, dp(18f)) else null
                mark?.setBounds(0, 0, dp(18f), dp(18f))
                setCompoundDrawables(mark ?: android.graphics.drawable.ColorDrawable(0).apply { setBounds(0, 0, dp(18f), dp(18f)) }, null, null, null)
                compoundDrawablePadding = dp(10f)
                contentDescription = if (on) L.t("{}, selected", r.name) else r.name
            })
        }
        val scroll = android.widget.ScrollView(this).apply { addView(list) }
        val maxRows = 6
        box.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (recs.size > maxRows) dp(44f * maxRows) else LinearLayout.LayoutParams.WRAP_CONTENT,
        ))
        box.addView(View(this).apply { setBackgroundColor(0x33FFFFFF) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply { setMargins(dp(8f), dp(4f), dp(8f), dp(4f)) })
        box.addView(row("Saved setups", 0xFFF1F4F2.toInt(), false) { closeMenu(); setupList.showSetupList() })
        box.addView(row("Multi tap here", 0xFFF1F4F2.toInt(), false) { closeMenu(); multiTap.startMultiTap() })
        box.addView(row("Auto tap here", 0xFFF1F4F2.toInt(), false) { closeMenu(); quickTap.startQuickTap() })
        box.addView(row("Open NNA Clicker", 0xFFF1F4F2.toInt(), false) { closeMenu(); openApp() })
        box.addView(row("Shrink panel", 0xFFF1F4F2.toInt(), false) { setMinimized(true) })

        val size = screenSize()
        val w = minOf(dp(280f), size.x - dp(16f))
        val params = overlayParams(
            w, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        box.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(size.y, View.MeasureSpec.AT_MOST),
        )
        params.x = anchorParams.x.coerceIn(0, maxOf(0, size.x - w))
        // Before its first layout the panel reports height 0; fall back to its button height.
        val anchorH = if (anchor.height > 0) anchor.height else dp(52f)
        val below = anchorParams.y + anchorH + dp(6f)
        params.y = if (below + box.measuredHeight <= size.y) below
        else maxOf(0, anchorParams.y - box.measuredHeight - dp(6f))
        box.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { closeMenu(); true } else false
        }
        menuView = box
        wm.addView(box, params)
    }

    /** Screen as a half-resolution frame, with the panel hidden. Used by the image step "Test" button. */
    fun captureFrame(cb: (ScreenFrame?) -> Unit) {
        notice.remove()
        closeMenu()
        panel?.visibility = View.INVISIBLE
        handler.postDelayed({
            val done = { f: ScreenFrame? -> handler.post { panel?.visibility = View.VISIBLE; cb(f) } }
            val backend = if (useShizukuNow()) ShizukuBridge.backend else null
            when {
                backend != null -> Thread {
                    val png = try { backend.snap() } catch (e: Exception) { null }
                    val f = png?.let { bytes ->
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { b ->
                            val px = IntArray(b.width * b.height)
                            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                            ImageMatcher.downscale(px, b.width, b.height).also { b.recycle() }
                        }
                    }
                    if (f == null && Build.VERSION.SDK_INT >= 30) A11yCapture.frame(this) { done(it) } else done(f)
                }.start()
                Build.VERSION.SDK_INT >= 30 -> A11yCapture.frame(this) { done(it) }
                else -> done(null)
            }
        }, 150)
    }

    private fun openApp() {
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    private fun onRecordPressed() {
        closeMenu()
        when (state) {
            State.IDLE -> startRecording()
            State.RECORDING -> stopRecording()
            State.PLAYING -> {}
        }
    }

    private fun onPlayPressed() {
        closeMenu()
        when (state) {
            State.IDLE -> startPlaying()
            State.PLAYING -> stopPlaying()
            State.RECORDING -> {}
        }
    }

    // ---------- merekam ----------

    private fun startRecording() {
        notice.remove()
        recorded.clear()
        recordedImages.clear()
        held.clear()
        anchoring = false
        recordStart = SystemClock.uptimeMillis()
        shizukuActive = false

        val size = screenSize()
        if (useShizukuNow()) {
            val rot = rotation()
            val natW = if (rot % 2 == 1) size.y else size.x
            val natH = if (rot % 2 == 1) size.x else size.y
            val svc = ShizukuBridge.backend
            val ok = try { svc?.startRecord(natW, natH, rot, storage.smartRecord) == true } catch (e: Exception) { false }
            if (ok) {
                shizukuActive = true
            } else {
                val err = try { svc?.lastError() } catch (e: Exception) { null }
                toast("Shizuku recording failed, using standard mode. ${err ?: ""}")
            }
        }

        // Mode Shizuku: hanya bingkai merah (tidak menangkap sentuhan).
        // Mode biasa: lapisan penangkap sentuhan.
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (shizukuActive) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val params = overlayParams(size.x, size.y, flags)
        val view = CaptureView(this, recordStart) { g -> onGestureCaptured(g) }
        capture = view
        captureParams = params
        wm.addView(view, params)
        bringPanelToFront()

        state = State.RECORDING
        updatePanel()
        handler.post(ticker)
    }

    private fun onGestureCaptured(g: RecGesture) {
        if (state != State.RECORDING || shizukuActive) return
        val prev = recorded.lastOrNull()
        recorded.add(g)
        // A touch made while the picture for the previous one is taken waits its turn.
        if (anchoring) { held.add(g); return }
        // Smart recording: the app below hasn't seen this touch yet, so the screen now is the one
        // the touch was meant for. Keep a small picture of it, then pass the touch on.
        // Touches in a fast sequence (or while an earlier one is still on its way) get no picture.
        val spaced = prev == null || g.at - (prev.at + prev.duration) >= Anchor.MIN_GAP_MS
        if (storage.smartRecord && Build.VERSION.SDK_INT >= 30 && spaced) {
            anchoring = true
            // Give the capture layer a frame to clear the finger trail before the screenshot.
            handler.postDelayed({
                A11yCapture.frame(this) { f ->
                    handler.post {
                        anchoring = false
                        val p0 = g.strokes.first().points.first()
                        val size = screenSize()
                        if (f != null) g.anchor = Anchor.cut(f, p0.x, p0.y, size.x, size.y)
                        val queue = listOf(g) + held
                        held.clear()
                        if (state == State.RECORDING) passAll(queue)
                    }
                }
            }, 40)
        } else {
            passThrough(g)
        }
    }

    /** A smart recording picture is being taken. */
    private var anchoring = false

    /** Touches made while [anchoring]; passed on in order afterwards. */
    private val held = mutableListOf<RecGesture>()

    private fun passAll(gs: List<RecGesture>) {
        if (gs.isEmpty()) return
        passThrough(gs[0]) { passAll(gs.drop(1)) }
    }

    /**
     * Mode biasa: teruskan gerakan yang barusan direkam ke aplikasi di bawah —
     * matikan sentuhan lapisan perekam sebentar, kirim gerakan, lalu nyalakan lagi.
     */
    private fun passThrough(g: RecGesture, then: () -> Unit = {}) {
        setCaptureTouchable(false)
        handler.postDelayed({
            GestureRunner.run(this, g, 1f, handler, { true }) {
                handler.postDelayed({
                    if (state == State.RECORDING) setCaptureTouchable(true)
                    then()
                }, 10)
            }
        }, 20)
    }

    private fun setCaptureTouchable(touchable: Boolean) {
        val v = capture ?: return
        val p = captureParams ?: return
        p.flags = if (touchable) {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { wm.updateViewLayout(v, p) }
    }

    private fun removeCapture() {
        capture?.let { runCatching { wm.removeView(it) } }
        capture = null
        captureParams = null
    }

    private fun stopRecording() {
        handler.removeCallbacks(ticker)
        removeCapture()
        state = State.IDLE
        updatePanel()

        val gestures: MutableList<RecGesture> = if (shizukuActive) {
            shizukuActive = false
            val r = try {
                ShizukuBridge.backend?.stopRecord()
            } catch (e: Exception) {
                null
            }
            val rect = panelRect()
            (r?.gestures ?: mutableListOf()).filterNot { g ->
                val p = g.strokes.first().points.first()
                rect != null && rect.contains(p.x.toInt(), p.y.toInt())
            }.toMutableList()
        } else {
            recorded.toMutableList()
        }
        recorded.clear()
        val images = recordedImages.toMutableList()
        recordedImages.clear()

        if (gestures.isEmpty() && images.isEmpty()) {
            toast("Nothing recorded")
            return
        }
        val name = L.t("Recording {}", SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date()))
        val rec = Recording(UUID.randomUUID().toString(), name, System.currentTimeMillis(), gestures, images)
        screenSize().let { rec.screenW = it.x; rec.screenH = it.y }
        storage.save(rec)
        storage.selectedId = rec.id
        toast(if (images.isEmpty()) "Saved: $name" else "Saved: $name. Open the editor to choose the image areas.")
        onChanged?.invoke()
    }

    // ---------- memutar ----------

    /**
     * Play recording [id] starting at the step at time [at] (first loop only), after
     * at least [minDelayMs], so there is time to switch to the game.
     */
    fun playFrom(id: String, at: Long, minDelayMs: Long = 3000) {
        if (state != State.IDLE) return
        storage.selectedId = id
        showPanel()
        startPlaying(at, minDelayMs)
        onChanged?.invoke()
    }

    /** Start [id] from another app (see [Automation]). Ignored while recording or already playing. */
    fun playFromAutomation(id: String) {
        when (state) {
            State.RECORDING -> toast("Automation: stop recording first")
            State.PLAYING -> toast("Automation: already playing")
            State.IDLE -> {
                storage.selectedId = id
                showPanel()
                startPlaying()
                onChanged?.invoke()
            }
        }
    }

    /** Stop playback from another app (see [Automation]). */
    fun stopFromAutomation() {
        if (state == State.PLAYING) stopPlaying(byUser = true)
    }

    private var stopByUser = false

    private fun startPlaying(fromAt: Long = -1, minDelayMs: Long = 0) {
        notice.remove()
        multiTap.removeMultiGhost()
        // Recordings from another phone are scaled to this screen (touch steps only).
        val rec = storage.selected()?.let { r -> screenSize().let { r.scaledTo(it.x, it.y) } }
        if (rec == null || Program(rec).isEmpty) {
            toast("No recording selected")
            return
        }
        rec.startAt = fromAt
        stopByUser = false
        paused = false
        playingRec = rec
        val cfg = storage.settingsFor(rec)
        playLoops = cfg.loops
        playMaxMin = cfg.maxMinutes
        val startDelay = maxOf(cfg.startDelayMs, minDelayMs)
        if (rec.images.any { !it.ready }) toast("Some image steps have no area yet and will be skipped")
        // Image matching corrects for the dim layer; keep it light enough to still see details.
        rec.dim = if (storage.dimScreen) dimFraction(rec) else 0f
        val loops = cfg.loops
        state = State.PLAYING
        updatePanel()
        if (rec.id == AutoTap.QUICK_TAP_ID || rec.id == AutoTap.MULTI_TAP_ID) runPill.showRunPill(rec)
        status.text = L.t("Starting…")
        playTotal = Program(rec).steps.size
        playLoopNow = 1
        playStepNow = -1
        showDim()
        playStartedAt = SystemClock.uptimeMillis()
        if (playMaxMin > 0) {
            limitLeft = playMaxMin * 60_000L
            limitFrom = SystemClock.uptimeMillis()
            handler.postDelayed(limitStop, limitLeft)
        }

        if (useShizukuNow()) {
            val svc = ShizukuBridge.backend!!
            val ok = try {
                svc.play(
                    rec, loops, cfg.speed, cfg.intervalMs, startDelay,
                    cfg.jitterPx, cfg.jitterPct,
                )
            } catch (e: Exception) {
                false
            }
            if (ok) {
                shizukuActive = true
                handler.post(ticker)
                return
            }
            val err = try { svc.lastError() } catch (e: Exception) { "" }
            toast("Shizuku playback failed, using standard mode. $err")
        }

        shizukuActive = false
        player = Player(
            svc = this,
            rec = rec,
            loops = loops,
            speed = cfg.speed,
            intervalMs = cfg.intervalMs,
            startDelayMs = startDelay,
            jitterPx = cfg.jitterPx,
            jitterPct = cfg.jitterPct,
            onLoop = { n -> playLoopNow = n; status.text = playText() },
            onStep = { i -> playStepNow = i; status.text = playText() },
            onFinish = { err -> finishPlaying(err) },
            onRecover = { toast("Recovered, continuing") },
        ).also { it.start() }
    }

    private fun stopPlaying(byUser: Boolean = true) {
        stopByUser = byUser
        if (shizukuActive) {
            try { ShizukuBridge.backend?.stopPlay() } catch (_: Exception) {}
            finishPlaying()
        } else {
            player?.stop()
        }
    }

    /** Batas waktu putar tercapai. */
    private val limitStop = Runnable {
        if (state == State.PLAYING) {
            stopPlaying(byUser = false)
            notice.show("Auto stopped after $playMaxMin min")
        }
    }

    /** Vibrate and play the notification sound, so you notice that playback ended while away. */
    private fun alert() {
        try {
            val vib = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator
            }
            val pattern = longArrayOf(0, 400, 200, 400, 200, 400)
            if (Build.VERSION.SDK_INT >= 26) vib?.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1))
            else @Suppress("DEPRECATION") vib?.vibrate(pattern, -1)
        } catch (_: Exception) {}
        try {
            val uri = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)
            android.media.RingtoneManager.getRingtone(this, uri)?.play()
        } catch (_: Exception) {}
    }

    private fun playText(): String {
        if (paused) return L.t("Paused")
        val loopPart = if (playLoops == 0) L.t("Loop {}", playLoopNow) else L.t("Loop {}", "$playLoopNow/$playLoops")
        return if (playStepNow >= 0 && playTotal > 0) "$loopPart · ${playStepNow + 1}/$playTotal" else loopPart
    }

    private fun showDim() {
        if (dimView != null) return
        val size = screenSize()
        val params = overlayParams(
            size.x, size.y,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        val v = View(this)
        if (storage.dimScreen) {
            val a = (dimFraction(storage.selected()) * 255).toInt().coerceIn(0, 255)
            v.setBackgroundColor(a shl 24)
            params.screenBrightness = 0.01f
        } else {
            v.setBackgroundColor(0)
        }
        try {
            wm.addView(v, params)
            dimView = v
            bringPanelToFront()
        } catch (_: Exception) {}
    }

    private fun dimFraction(rec: Recording?): Float {
        val level = storage.dimLevel / 100f
        return if (rec?.hasImages == true) minOf(level, 0.6f) else level
    }

    // ---------- screenshots ----------

    /**
     * Camera button. While recording: mark "wait for this screen" at this moment.
     * Otherwise: save a screenshot to use for an image step later.
     */
    private fun snap() {
        if (snapping) return
        snapping = true
        notice.remove()
        val at = SystemClock.uptimeMillis() - recordStart
        val recording = state == State.RECORDING
        val size = screenSize()
        // Hide our own overlays so they don't end up in the template.
        panel?.visibility = View.INVISIBLE
        capture?.visibility = View.INVISIBLE
        handler.postDelayed({
            captureScreen { png ->
                handler.post {
                    panel?.visibility = View.VISIBLE
                    capture?.visibility = View.VISIBLE
                    snapping = false
                    if (png == null) {
                        toast(
                            if (Build.VERSION.SDK_INT < 30 && !useShizukuNow()) "Screenshots need Android 11 or later, or Shizuku"
                            else "Couldn't take a screenshot. Try again."
                        )
                        return@post
                    }
                    val name = storage.saveSnap(png)
                    if (recording && state == State.RECORDING) {
                        recordedImages.add(ImageStep(at, name, screenW = size.x, screenH = size.y))
                        toast("Image step added")
                    } else {
                        toast("Screenshot saved. Use it in the editor with Add image step.")
                    }
                }
            }
        }, 150)
    }

    /** PNG of the screen through Shizuku when connected, otherwise the accessibility screenshot. */
    private fun captureScreen(cb: (ByteArray?) -> Unit) {
        val backend = if (useShizukuNow()) ShizukuBridge.backend else null
        if (backend != null) {
            Thread {
                val png = try { backend.snap() } catch (e: Exception) { null }
                if (png != null || Build.VERSION.SDK_INT < 30) cb(png) else a11yPng(cb)
            }.start()
        } else if (Build.VERSION.SDK_INT >= 30) {
            a11yPng(cb)
        } else cb(null)
    }

    private fun a11yPng(cb: (ByteArray?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { cb(null); return }
        A11yCapture.bitmap(this) { bmp ->
            if (bmp == null) { cb(null); return@bitmap }
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            cb(out.toByteArray())
        }
    }

    private fun hideDim() {
        dimView?.let { runCatching { wm.removeView(it) } }
        dimView = null
    }

    private fun finishPlaying(error: String? = null) {
        if (state != State.PLAYING) return
        if (!stopByUser && storage.alertDone) alert()
        hideDim()
        multiTap.removeMultiGhost()
        runPill.removeRunPill()
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(limitStop)
        val (waited, missed) = if (shizukuActive) {
            RunLogEntry.parseCounts(try { ShizukuBridge.backend?.smartCounts() ?: "" } catch (e: Exception) { "" })
        } else {
            player?.program?.let { Pair(it.smartWaited, it.smartMissed) } ?: Pair(0, 0)
        }
        player = null
        shizukuActive = false
        paused = false
        state = State.IDLE
        updatePanel()
        onChanged?.invoke()
        val rec = playingRec
        playingRec = null
        if (error != null) {
            // With a run log entry the message comes after its screenshot, so it isn't in the picture.
            if (rec == null || stopByUser) notice.show(error)
        }
        if (rec == null) return
        if (error != null && !stopByUser) {
            logFailure(rec, error, waited, missed)
        } else if (waited > 0 || missed > 0) {
            // No problem at the end, but show what smart wait did.
            val entry = RunLogEntry(
                System.currentTimeMillis(), rec.id, rec.name, 0, -1, -1, -1, "Playback ended without a problem.",
                waited = waited, missed = missed, done = true,
            )
            Thread { runCatching { storage.addRunLog(entry, null) } }.start()
        }
    }

    /**
     * Save the screen right after playback stopped with an error, so you can see what was
     * on screen instead of the expected image, and fix the step from the run log.
     */
    private fun logFailure(rec: Recording, error: String, waited: Int, missed: Int) {
        val (stepNo, closest, need) = RunLogEntry.parse(error)
        val step = Program(rec).steps.getOrNull(stepNo - 1)
        val stepAt = step?.at ?: -1L
        val editorNo = if (stepAt >= 0) rec.steps().indexOfFirst { it.at == stepAt } + 1 else stepNo
        val entry = RunLogEntry(
            System.currentTimeMillis(), rec.id, rec.name, editorNo, stepAt, closest, need, error,
            waited = waited, missed = missed, touch = step is RecGesture,
        )
        // Let the dim layer go away first, and keep the panel out of the picture.
        handler.postDelayed({
            panel?.visibility = View.INVISIBLE
            handler.postDelayed({
                captureScreen { png ->
                    handler.post {
                        panel?.visibility = View.VISIBLE
                        if (state == State.IDLE && isPanelShown) notice.show(error)
                        Thread { runCatching { storage.addRunLog(entry, png) } }.start()
                        onChanged?.invoke()
                    }
                }
            }, 150)
        }, 250)
    }

    /** Dipanggil dari tombol volume dan MainActivity. */
    fun stopAll() {
        multiTap.removeMultiGhost()
        when (state) {
            State.RECORDING -> stopRecording()
            State.PLAYING -> stopPlaying()
            State.IDLE -> {}
        }
    }
}
