package com.example.jarvix.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.GuideOverlayHint

/**
 * WindowManager-based overlay service for the Power edition providing:
 * 1. An always-visible draggable floating status pill with a 1-tap Stop button
 * 2. A click-through transparent Guide/Dry-Run highlight canvas
 * 3. A floating confirmation / CAPTCHA-handover prompt card
 */
class PowerOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var pillView: LinearLayout? = null
    private var pillStatusText: TextView? = null
    private var pillModeBadge: TextView? = null
    private var guideView: GuideCanvasView? = null
    private var promptView: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        activeService = this
        flushPendingActions(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HIDE_ALL) {
            hideAllViews()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        hideAllViews()
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun canDraw(): Boolean = Settings.canDrawOverlays(this)

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    fun showFloatingPill(status: String, mode: AgentOperationMode, isPaused: Boolean) {
        if (!canDraw()) return
        mainHandler.post {
            val wm = windowManager ?: return@post
            if (pillView == null) {
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#E6141824"))
                        cornerRadius = dp(24).toFloat()
                        setStroke(dp(1), Color.parseColor("#5566CCFF"))
                    }
                }

                val badge = TextView(this).apply {
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2563EB"))
                        cornerRadius = dp(12).toFloat()
                    }
                }
                val statusLabel = TextView(this).apply {
                    textSize = 12f
                    setTextColor(Color.parseColor("#F1F5F9"))
                    setPadding(dp(8), 0, dp(8), 0)
                    maxLines = 1
                }
                val stopBtn = Button(this).apply {
                    text = "STOP"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    minHeight = 0
                    minimumHeight = 0
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#DC2626"))
                        cornerRadius = dp(14).toFloat()
                    }
                    setOnClickListener {
                        onGlobalStopRequested?.invoke()
                    }
                }

                container.addView(badge)
                container.addView(statusLabel)
                container.addView(stopBtn)

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = dp(48)
                }

                attachDragTouch(container, params, wm)
                try {
                    wm.addView(container, params)
                    pillView = container
                    pillStatusText = statusLabel
                    pillModeBadge = badge
                    pillParams = params
                } catch (_: Exception) {
                }
            }

            pillModeBadge?.text = mode.label.uppercase()
            pillModeBadge?.background = GradientDrawable().apply {
                setColor(
                    when {
                        isPaused -> Color.parseColor("#D97706")
                        mode == AgentOperationMode.GUIDE -> Color.parseColor("#0D9488")
                        mode == AgentOperationMode.DRY_RUN -> Color.parseColor("#7C3AED")
                        else -> Color.parseColor("#2563EB")
                    }
                )
                cornerRadius = dp(12).toFloat()
            }
            pillStatusText?.text = status.take(32)
        }
    }

    private fun attachDragTouch(view: View, params: WindowManager.LayoutParams, wm: WindowManager) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }
    }

    fun showGuideHint(hint: GuideOverlayHint) {
        if (!canDraw()) return
        mainHandler.post {
            val wm = windowManager ?: return@post
            if (guideView == null) {
                val canvas = GuideCanvasView(this)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                try {
                    wm.addView(canvas, params)
                    guideView = canvas
                } catch (_: Exception) {
                }
            }
            guideView?.updateHint(hint)
        }
    }

    fun showActionPrompt(
        title: String,
        message: String,
        primaryLabel: String,
        secondaryLabel: String,
        onPrimary: () -> Unit,
        onSecondary: () -> Unit
    ) {
        if (!canDraw()) return
        mainHandler.post {
            val wm = windowManager ?: return@post
            removePromptView()

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#F51A2030"))
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), Color.parseColor("#88F59E0B"))
                }
            }

            val titleTv = TextView(this).apply {
                text = title
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor("#FBBF24"))
            }
            val msgTv = TextView(this).apply {
                text = message
                textSize = 13f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(0, dp(6), 0, dp(12))
            }
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val secBtn = Button(this).apply {
                text = secondaryLabel
                textSize = 12f
                setTextColor(Color.parseColor("#FCA5A5"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33DC2626"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(14), dp(6), dp(14), dp(6))
                setOnClickListener {
                    removePromptView()
                    onSecondary()
                }
            }
            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), 1)
            }
            val priBtn = Button(this).apply {
                text = primaryLabel
                textSize = 12f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(16), dp(6), dp(16), dp(6))
                setOnClickListener {
                    removePromptView()
                    onPrimary()
                }
            }

            btnRow.addView(secBtn)
            btnRow.addView(spacer)
            btnRow.addView(priBtn)
            card.addView(titleTv)
            card.addView(msgTv)
            card.addView(btnRow)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(32)
            }

            try {
                wm.addView(card, params)
                promptView = card
            } catch (_: Exception) {
            }
        }
    }

    fun clearPromptAndGuide() {
        mainHandler.post {
            removePromptView()
            removeGuideView()
        }
    }

    private fun hideAllViews() {
        mainHandler.post {
            removePromptView()
            removeGuideView()
            pillView?.let {
                try { windowManager?.removeViewImmediate(it) } catch (_: Exception) {}
            }
            pillView = null
            pillStatusText = null
            pillModeBadge = null
            pillParams = null
        }
    }

    private fun removePromptView() {
        promptView?.let {
            try { windowManager?.removeViewImmediate(it) } catch (_: Exception) {}
        }
        promptView = null
    }

    private fun removeGuideView() {
        guideView?.let {
            try { windowManager?.removeViewImmediate(it) } catch (_: Exception) {}
        }
        guideView = null
    }

    private class GuideCanvasView(context: Context) : View(context) {
        private var currentHint: GuideOverlayHint? = null

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8f
            color = Color.parseColor("#22D3EE")
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#2822D3EE")
        }
        private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#E60F172A")
        }
        private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.DEFAULT_BOLD
        }

        fun updateHint(hint: GuideOverlayHint) {
            currentHint = hint
            val accent = if (hint.isDryRun) "#A855F7" else "#22D3EE"
            val fill = if (hint.isDryRun) "#28A855F7" else "#2822D3EE"
            strokePaint.color = Color.parseColor(accent)
            fillPaint.color = Color.parseColor(fill)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val hint = currentHint ?: return
            val rect = RectF(
                hint.left.toFloat(),
                hint.top.toFloat(),
                hint.right.toFloat(),
                hint.bottom.toFloat()
            )
            canvas.drawRoundRect(rect, 18f, 18f, fillPaint)
            canvas.drawRoundRect(rect, 18f, 18f, strokePaint)

            val label = hint.label.take(45)
            val textWidth = labelTextPaint.measureText(label)
            val pad = 16f
            val boxTop = if (rect.top > 120f) rect.top - 72f else rect.bottom + 16f
            val boxLeft = rect.left.coerceIn(16f, (width - textWidth - pad * 2f - 16f).coerceAtLeast(16f))
            val labelRect = RectF(boxLeft, boxTop, boxLeft + textWidth + pad * 2f, boxTop + 56f)
            canvas.drawRoundRect(labelRect, 14f, 14f, labelBgPaint)
            canvas.drawText(label, labelRect.left + pad, labelRect.bottom - 16f, labelTextPaint)
        }
    }

    companion object {
        private const val ACTION_HIDE_ALL = "com.example.jarvix.overlay.HIDE_ALL"
        private const val MAX_PENDING_ACTIONS = 8
        private val mainHandler = Handler(Looper.getMainLooper())
        private val pendingLock = Any()
        private val pendingActions = ArrayDeque<(PowerOverlayService) -> Unit>()

        @Volatile
        var activeService: PowerOverlayService? = null
            private set

        @Volatile
        var onGlobalStopRequested: (() -> Unit)? = null

        fun enqueueOrRun(context: Context, action: (PowerOverlayService) -> Unit) {
            if (!Settings.canDrawOverlays(context)) return
            val existing = activeService
            if (existing != null) {
                action(existing)
                return
            }
            synchronized(pendingLock) {
                while (pendingActions.size >= MAX_PENDING_ACTIONS) {
                    pendingActions.removeFirst()
                }
                pendingActions.addLast(action)
            }
            ensureStarted(context)
        }

        fun clearPendingActions() {
            synchronized(pendingLock) {
                pendingActions.clear()
            }
        }

        private fun flushPendingActions(service: PowerOverlayService) {
            val toRun = synchronized(pendingLock) {
                if (pendingActions.isEmpty()) return
                val snapshot = pendingActions.toList()
                pendingActions.clear()
                snapshot
            }
            mainHandler.post {
                if (activeService === service) {
                    toRun.forEach { it(service) }
                }
            }
        }

        fun ensureStarted(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            try {
                context.startService(Intent(context, PowerOverlayService::class.java))
            } catch (_: Exception) {
                clearPendingActions()
            }
        }

        fun stopOverlay(context: Context) {
            clearPendingActions()
            val service = activeService ?: return
            service.hideAllViews()
            service.stopSelf()
        }
    }
}
