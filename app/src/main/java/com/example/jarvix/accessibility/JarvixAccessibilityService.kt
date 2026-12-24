package com.example.jarvix.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.Surface
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Native Android Accessibility Service implementation for JarviX.
 * Hardened with off-main tree traversal, password/sensitive text redaction,
 * bounded depth/node traversal, safe node recycling, lifecycle rebind handling,
 * alternative label matching, and ACTION_IME_ENTER search submission.
 */
class JarvixAccessibilityService : AccessibilityService() {

    @Volatile
    private var lastEventElapsedMs: Long = SystemClock.elapsedRealtime()

    @Volatile
    private var currentPackageName: String? = null

    @Volatile
    private var currentActivityName: String? = null

    companion object {
        private const val TAG = "JarvixAccessibility"
        private const val MAX_TRAVERSAL_DEPTH = 40
        private const val MAX_COLLECTED_NODES = 600
        private const val QUIET_WINDOW_MS = 450L
        private const val STABLE_POLL_MS = 100L
        private const val TAP_DURATION_MS = 100L
        private const val SWIPE_DEFAULT_DURATION_MS = 300L
        private const val SCROLL_START_FRACTION = 0.75f
        private const val SCROLL_END_FRACTION = 0.25f

        @Volatile
        var instance: JarvixAccessibilityService? = null
            private set

        /**
         * Pure helper for unit tests: redacts password or PIN text before exposing UI observations.
         */
        internal fun redactIfSensitive(text: String?, isPassword: Boolean, inputType: Int): String? {
            if (text.isNullOrEmpty()) return text
            val isPasswordInputType = (inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 ||
                (inputType and InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) != 0 ||
                (inputType and InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) != 0 ||
                (inputType and InputType.TYPE_NUMBER_VARIATION_PASSWORD) != 0
            return if (isPassword || isPasswordInputType) "[REDACTED]" else text
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "JarvixAccessibilityService Connected")
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        instance = this
        Log.d(TAG, "JarvixAccessibilityService Rebound")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.d(TAG, "JarvixAccessibilityService Unbound")
        instance = null
        return true // allow onRebind
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "JarvixAccessibilityService Destroyed")
        instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        lastEventElapsedMs = SystemClock.elapsedRealtime()
        // Only update window package/activity on actual window state transitions
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            val cls = event.className?.toString()
            if (!pkg.isNullOrBlank()) currentPackageName = pkg
            if (!cls.isNullOrBlank()) currentActivityName = cls
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "JarvixAccessibilityService Interrupted")
    }

    suspend fun getDeviceInfo(): DeviceInfo {
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            osVersion = Build.VERSION.SDK_INT
        )
    }

    private fun getWindowDimensions(): Triple<Int, Int, Float> {
        val density = resources.displayMetrics.density
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    Triple(bounds.width(), bounds.height(), density)
                } else {
                    val dm = resources.displayMetrics
                    Triple(dm.widthPixels, dm.heightPixels, dm.density)
                }
            } catch (_: Exception) {
                val dm = resources.displayMetrics
                Triple(dm.widthPixels, dm.heightPixels, dm.density)
            }
        } else {
            val dm = resources.displayMetrics
            Triple(dm.widthPixels, dm.heightPixels, dm.density)
        }
    }

    private fun getDisplayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                display?.rotation ?: Surface.ROTATION_0
            } catch (_: Exception) {
                Surface.ROTATION_0
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                (getSystemService(WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation ?: Surface.ROTATION_0
            } catch (_: Exception) {
                Surface.ROTATION_0
            }
        }
    }

    suspend fun observeScreen(): ScreenObservation = withContext(Dispatchers.Default) {
        val (width, height, density) = getWindowDimensions()
        val currentRotation = getDisplayRotation()
        val root = try {
            rootInActiveWindow
        } catch (_: IllegalStateException) {
            null
        } ?: return@withContext ScreenObservation(
            elements = emptyList(),
            screenWidth = width,
            screenHeight = height,
            density = density,
            rotation = currentRotation,
            packageName = currentPackageName,
            activityName = currentActivityName,
            errorCode = ErrorCode.OBSERVATION_UNAVAILABLE
        )

        val elements = mutableListOf<UiElement>()
        val activePackage = try {
            traverseNode(root, elements, depth = 0)
            root.packageName?.toString() ?: currentPackageName
        } catch (e: Exception) {
            Log.w(TAG, "Screen traversal interrupted: ${e.message}")
            currentPackageName
        } finally {
            safeRecycle(root)
        }

        val errorCode = if (elements.isEmpty()) ErrorCode.OBSERVATION_UNAVAILABLE else ErrorCode.NONE

        ScreenObservation(
            elements = elements,
            screenWidth = width,
            screenHeight = height,
            density = density,
            rotation = currentRotation,
            packageName = activePackage,
            activityName = currentActivityName,
            errorCode = errorCode
        )
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo,
        elements: MutableList<UiElement>,
        depth: Int
    ) {
        if (depth > MAX_TRAVERSAL_DEPTH || elements.size >= MAX_COLLECTED_NODES) return

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val safeText = redactIfSensitive(node.text?.toString(), node.isPassword, node.inputType)
        val hasContent = !safeText.isNullOrEmpty() ||
            !node.contentDescription.isNullOrEmpty() ||
            !node.viewIdResourceName.isNullOrEmpty()

        if (node.isVisibleToUser && (!bounds.isEmpty || hasContent)) {
            elements.add(
                UiElement(
                    text = safeText,
                    contentDescription = node.contentDescription?.toString(),
                    viewIdResourceName = node.viewIdResourceName,
                    className = node.className?.toString(),
                    bounds = Rect(bounds),
                    isClickable = node.isClickable,
                    isEditable = node.isEditable,
                    isScrollable = node.isScrollable,
                    isVisible = node.isVisibleToUser,
                    isEnabled = node.isEnabled,
                    isCheckable = node.isCheckable,
                    isChecked = node.isChecked,
                    isFocused = node.isFocused,
                    packageName = node.packageName?.toString() ?: currentPackageName,
                    role = getRoleFromNode(node)
                )
            )
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (elements.size >= MAX_COLLECTED_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: IllegalStateException) {
                null
            }
            if (child != null) {
                try {
                    traverseNode(child, elements, depth + 1)
                } finally {
                    safeRecycle(child)
                }
            }
        }
    }

    private fun getRoleFromNode(node: AccessibilityNodeInfo): String? {
        try {
            val compat = AccessibilityNodeInfoCompat.wrap(node)
            val roleDesc = compat.roleDescription?.toString()
            if (!roleDesc.isNullOrEmpty()) return roleDesc
        } catch (_: Exception) {
        }
        return getRoleFromClassName(node.className?.toString())
    }

    private fun getRoleFromClassName(className: String?): String? {
        if (className == null) return null
        return when {
            className.contains("Button", ignoreCase = true) -> "button"
            className.contains("EditText", ignoreCase = true) -> "input"
            className.contains("CheckBox", ignoreCase = true) -> "checkbox"
            className.contains("RadioButton", ignoreCase = true) -> "radiobutton"
            className.contains("ImageView", ignoreCase = true) || className.contains("Image", ignoreCase = true) -> "image"
            className.contains("TextView", ignoreCase = true) -> "text"
            else -> className.substringAfterLast('.')
        }
    }

    suspend fun launchTarget(packageName: String): ActionResult = withContext(Dispatchers.Main) {
        try {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
                ?: return@withContext ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            ActionResult(ExecutionState.COMPLETED)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Activity not found for $packageName: ${e.message}")
            ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException launching $packageName: ${e.message}")
            ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        } catch (e: Exception) {
            Log.w(TAG, "Failed launching $packageName: ${e.message}")
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    suspend fun tap(target: UiTarget): ActionResult {
        val node = withContext(Dispatchers.Default) { findNode(target) }
            ?: run {
                // Direct bounds fallback if caller passed live-resolved bounds without text match
                val b = target.bounds
                if (b != null && !b.isEmpty) {
                    return dispatchTap(b.centerX().toFloat(), b.centerY().toFloat())
                }
                return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
            }

        val bounds = Rect()
        try {
            node.getBoundsInScreen(bounds)
        } finally {
            safeRecycle(node)
        }

        if (!bounds.isEmpty) {
            return dispatchTap(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    suspend fun longPress(target: UiTarget): ActionResult {
        val node = withContext(Dispatchers.Default) { findNode(target) }
            ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)

        val bounds = Rect()
        val longClicked = try {
            node.getBoundsInScreen(bounds)
            val lcNode = findAncestor(node) { it.isLongClickable }
            if (lcNode != null) {
                try {
                    lcNode.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                } finally {
                    if (lcNode !== node) safeRecycle(lcNode)
                }
            } else {
                false
            }
        } finally {
            safeRecycle(node)
        }

        if (longClicked) return ActionResult(ExecutionState.COMPLETED)
        if (!bounds.isEmpty) {
            val duration = ViewConfiguration.getLongPressTimeout().toLong().coerceAtLeast(600L)
            return dispatchSwipe(
                bounds.centerX().toFloat(),
                bounds.centerY().toFloat(),
                bounds.centerX().toFloat(),
                bounds.centerY().toFloat(),
                duration
            )
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    suspend fun inputText(text: String, target: UiTarget, submit: Boolean = false): ActionResult {
        val hasTargetCriteria = target.viewIdResourceName != null ||
            target.allCandidateLabels().isNotEmpty() ||
            target.className != null ||
            target.bounds != null ||
            target.role != null

        var targetNode: AccessibilityNodeInfo? = null
        for (retryCount in 0..4) {
            targetNode = withContext(Dispatchers.Default) {
                if (hasTargetCriteria) {
                    findNode(target) ?: findFocusedOrEditableNode()
                } else {
                    findFocusedOrEditableNode()
                }
            }
            if (targetNode != null) break
            delay(300L)
        }
        if (targetNode == null) return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)

        val editableNode = try {
            findEditableNodeDownward(targetNode, depth = 0)
        } finally {
            if (targetNode.isEditable.not()) {
                // Keep targetNode until after findEditableNodeDownward completes
            }
        }

        if (editableNode == null || !editableNode.isEditable) {
            if (editableNode !== targetNode) safeRecycle(editableNode)
            safeRecycle(targetNode)
            return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
        }

        return try {
            val bounds = Rect()
            editableNode.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                dispatchTap(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                delay(300L)
            }
            editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            editableNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            var textSet = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

            if (!textSet) {
                try {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("jarvix_input", text))
                    textSet = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                } catch (_: Exception) {}
            }

            if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                delay(200L)
                editableNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }

            if (textSet) {
                ActionResult(ExecutionState.COMPLETED)
            } else {
                ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
            }
        } finally {
            if (editableNode !== targetNode) safeRecycle(editableNode)
            safeRecycle(targetNode)
        }
    }

    /**
     * Strictly downward bounded search (fixes the old O(N*depth) parent-walk bug).
     */
    private fun findEditableNodeDownward(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        if (node.isEditable && node.isEnabled && node.isVisibleToUser) {
            return obtainCopy(node)
        }
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: IllegalStateException) { null } ?: continue
            val found = try {
                findEditableNodeDownward(child, depth + 1)
            } finally {
                safeRecycle(child)
            }
            if (found != null) return found
        }
        return null
    }

    suspend fun scroll(forward: Boolean): ActionResult {
        val root = try { rootInActiveWindow } catch (_: IllegalStateException) { null }
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD

        if (root != null) {
            val scrollable = try {
                findScrollableNode(root, depth = 0)
            } finally {
                safeRecycle(root)
            }
            if (scrollable != null) {
                val scrolled = try {
                    scrollable.performAction(action)
                } finally {
                    safeRecycle(scrollable)
                }
                if (scrolled) return ActionResult(ExecutionState.COMPLETED)
            }
        }

        val (width, height, _) = getWindowDimensions()
        val startX = width / 2f
        val (startY, endY) = if (forward) {
            (height * SCROLL_START_FRACTION) to (height * SCROLL_END_FRACTION)
        } else {
            (height * SCROLL_END_FRACTION) to (height * SCROLL_START_FRACTION)
        }
        return dispatchSwipe(startX, startY, startX, endY, SWIPE_DEFAULT_DURATION_MS)
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = SWIPE_DEFAULT_DURATION_MS
    ): ActionResult {
        return dispatchSwipe(startX, startY, endX, endY, durationMs.coerceIn(50L, 5000L))
    }

    suspend fun pressBack(): ActionResult {
        val success = performGlobalAction(GLOBAL_ACTION_BACK)
        return if (success) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    suspend fun takeScreenshotAction(): ActionResult {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val ok = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (ok) ActionResult(ExecutionState.COMPLETED) else ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
        }
    }

    suspend fun performSystemGlobal(action: String): ActionResult {
        val globalId = when (action.lowercase()) {
            "home", "go home" -> GLOBAL_ACTION_HOME
            "recents", "recent apps", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification shade" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "quick settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "lock", "lock screen" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE)
            "power", "power dialog" -> GLOBAL_ACTION_POWER_DIALOG
            else -> return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
        }
        val ok = performGlobalAction(globalId)
        return if (ok) ActionResult(ExecutionState.COMPLETED) else ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    suspend fun waitForStableScreen(timeoutMillis: Long = 5000L): Boolean {
        val startTime = SystemClock.elapsedRealtime()
        // Wait briefly so a newly triggered transition has time to emit its first event
        delay(200L)
        while (SystemClock.elapsedRealtime() - startTime < timeoutMillis) {
            val timeSinceLastEvent = SystemClock.elapsedRealtime() - lastEventElapsedMs
            if (timeSinceLastEvent >= QUIET_WINDOW_MS) {
                return true
            }
            delay(STABLE_POLL_MS)
        }
        return false
    }

    private fun findNode(target: UiTarget): AccessibilityNodeInfo? {
        val root = try { rootInActiveWindow } catch (_: IllegalStateException) { null } ?: return null
        val matches = mutableListOf<AccessibilityNodeInfo>()
        try {
            collectMatchingNodes(root, target, matches, depth = 0)
            if (matches.isEmpty()) return null
            // Reject out-of-bounds index instead of silently tapping the wrong element
            if (target.index < 0 || target.index >= matches.size) {
                matches.forEach { safeRecycle(it) }
                return null
            }
            val selected = matches[target.index]
            matches.forEachIndexed { idx, n ->
                if (idx != target.index) safeRecycle(n)
            }
            return selected
        } finally {
            safeRecycle(root)
        }
    }

    private fun collectMatchingNodes(
        node: AccessibilityNodeInfo,
        target: UiTarget,
        matches: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > MAX_TRAVERSAL_DEPTH || matches.size >= 50) return

        if (node.isVisibleToUser && node.isEnabled && isNodeMatch(node, target)) {
            matches.add(obtainCopy(node))
        }

        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: IllegalStateException) { null } ?: continue
            try {
                collectMatchingNodes(child, target, matches, depth + 1)
            } finally {
                safeRecycle(child)
            }
        }
    }

    private fun isNodeMatch(node: AccessibilityNodeInfo, target: UiTarget): Boolean {
        if (target.viewIdResourceName != null) {
            val nodeResId = node.viewIdResourceName ?: ""
            val matchesId = nodeResId.equals(target.viewIdResourceName, ignoreCase = true) ||
                nodeResId.endsWith(":id/${target.viewIdResourceName}", ignoreCase = true)
            if (matchesId) return true
        }

        val labels = target.allCandidateLabels()
        if (labels.isNotEmpty()) {
            val nodeText = node.text?.toString()
            val nodeDesc = node.contentDescription?.toString()
            val matchesLabel = labels.any { label ->
                (nodeText != null && nodeText.contains(label, ignoreCase = true)) ||
                    (nodeDesc != null && nodeDesc.contains(label, ignoreCase = true))
            }
            if (!matchesLabel) return false
        }

        if (target.className != null) {
            val nodeClass = node.className?.toString() ?: return false
            if (!nodeClass.contains(target.className, ignoreCase = true)) return false
        }

        if (target.role != null) {
            val nodeRole = getRoleFromNode(node) ?: return false
            if (!nodeRole.equals(target.role, ignoreCase = true)) return false
        }

        if (target.bounds != null && !target.bounds.isEmpty && labels.isEmpty() && target.viewIdResourceName == null) {
            val nodeBounds = Rect()
            node.getBoundsInScreen(nodeBounds)
            if (nodeBounds != target.bounds) return false
        }

        val hasAnyCriteria = target.viewIdResourceName != null || labels.isNotEmpty() ||
            target.className != null || target.role != null || (target.bounds != null && !target.bounds.isEmpty)
        return hasAnyCriteria
    }

    private fun findAncestor(
        node: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (predicate(node)) return obtainCopy(node)
        var current: AccessibilityNodeInfo? = try { node.parent } catch (_: IllegalStateException) { null }
        var steps = 0
        while (current != null && steps < 10) {
            if (predicate(current)) {
                return current
            }
            val parent = try { current.parent } catch (_: IllegalStateException) { null }
            safeRecycle(current)
            current = parent
            steps++
        }
        if (current != null) safeRecycle(current)
        return null
    }

    /**
     * Two-pass lookup: prefers *focused* editable node first, then falls back to first visible enabled editable node.
     */
    private fun findFocusedOrEditableNode(): AccessibilityNodeInfo? {
        val root = try { rootInActiveWindow } catch (_: IllegalStateException) { null } ?: return null
        return try {
            findEditableByPredicate(root, depth = 0) { it.isFocused && it.isEditable && it.isVisibleToUser && it.isEnabled }
                ?: findEditableByPredicate(root, depth = 0) { it.isEditable && it.isVisibleToUser && it.isEnabled }
        } finally {
            safeRecycle(root)
        }
    }

    private fun findEditableByPredicate(
        node: AccessibilityNodeInfo,
        depth: Int,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        if (predicate(node)) return obtainCopy(node)
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: IllegalStateException) { null } ?: continue
            val found = try {
                findEditableByPredicate(child, depth + 1, predicate)
            } finally {
                safeRecycle(child)
            }
            if (found != null) return found
        }
        return null
    }

    private fun findScrollableNode(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        if (node.isScrollable && node.isVisibleToUser) return obtainCopy(node)
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: IllegalStateException) { null } ?: continue
            val found = try {
                findScrollableNode(child, depth + 1)
            } finally {
                safeRecycle(child)
            }
            if (found != null) return found
        }
        return null
    }

    private suspend fun dispatchTap(x: Float, y: Float): ActionResult {
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
        val path = Path().apply { moveTo(x, y) }
        return dispatchGesturePath(path, TAP_DURATION_MS)
    }

    private suspend fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        if (!startX.isFinite() || !startY.isFinite() || !endX.isFinite() || !endY.isFinite() ||
            startX < 0f || startY < 0f || endX < 0f || endY < 0f
        ) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        return dispatchGesturePath(path, durationMs.coerceIn(50L, 5000L))
    }

    private suspend fun dispatchGesturePath(path: Path, durationMs: Long): ActionResult =
        suspendCancellableCoroutine { cont ->
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()

            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(ActionResult(ExecutionState.COMPLETED))
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED))
                }
            }, null)

            if (!dispatched && cont.isActive) {
                cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED))
            }
        }

    @Suppress("DEPRECATION")
    private fun obtainCopy(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain(node)
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            node.recycle()
        } catch (_: IllegalStateException) {
        }
    }
}
