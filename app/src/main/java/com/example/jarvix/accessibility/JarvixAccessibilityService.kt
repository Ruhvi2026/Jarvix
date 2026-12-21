package com.example.jarvix.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Native Android Accessibility Service implementation for JarviX.
 * Captures real UI node hierarchies (ScreenObservation) and executes
 * semantic & gesture-based actions on the active device screen.
 */
@Suppress("DEPRECATION")
class JarvixAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    @Volatile
    private var lastEventTime: Long = System.currentTimeMillis()

    @Volatile
    private var currentPackageName: String? = null

    @Volatile
    private var currentClassName: String? = null

    companion object {
        private const val TAG = "JarvixAccessibility"

        @Volatile
        var instance: JarvixAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "JarvixAccessibilityService Connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.d(TAG, "JarvixAccessibilityService Unbound")
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "JarvixAccessibilityService Destroyed")
        instance = null
        serviceScope.cancel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.let { ev ->
            lastEventTime = System.currentTimeMillis()
            ev.packageName?.let { currentPackageName = it.toString() }
            ev.className?.let { currentClassName = it.toString() }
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

    suspend fun getScreenObservation(): ScreenObservation = observeScreen()

    suspend fun observeScreen(): ScreenObservation {
        val displayMetrics = resources.displayMetrics
        val root = rootInActiveWindow ?: return ScreenObservation(
            elements = emptyList(),
            screenWidth = displayMetrics.widthPixels,
            screenHeight = displayMetrics.heightPixels,
            density = displayMetrics.density,
            rotation = resources.configuration.orientation,
            packageName = currentPackageName,
            activityName = currentClassName
        )

        val elements = mutableListOf<UiElement>()
        traverseNode(root, elements)
        val activePackage = root.packageName?.toString() ?: currentPackageName
        root.recycle()

        return ScreenObservation(
            elements = elements,
            screenWidth = displayMetrics.widthPixels,
            screenHeight = displayMetrics.heightPixels,
            density = displayMetrics.density,
            rotation = resources.configuration.orientation,
            packageName = activePackage,
            activityName = currentClassName
        )
    }

    private fun traverseNode(node: AccessibilityNodeInfo, elements: MutableList<UiElement>) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val hasContent = !node.text.isNullOrEmpty() ||
                !node.contentDescription.isNullOrEmpty() ||
                !node.viewIdResourceName.isNullOrEmpty()

        if (node.isVisibleToUser && (!bounds.isEmpty || hasContent)) {
            elements.add(
                UiElement(
                    text = node.text?.toString(),
                    contentDescription = node.contentDescription?.toString(),
                    viewIdResourceName = node.viewIdResourceName,
                    className = node.className?.toString(),
                    bounds = bounds,
                    isClickable = node.isClickable,
                    isEditable = node.isEditable,
                    isScrollable = node.isScrollable,
                    isVisible = node.isVisibleToUser,
                    isEnabled = node.isEnabled,
                    isCheckable = node.isCheckable,
                    isChecked = node.isChecked,
                    isFocused = node.isFocused,
                    packageName = node.packageName?.toString() ?: currentPackageName
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNode(child, elements)
                child.recycle()
            }
        }
    }

    suspend fun launchTarget(packageName: String): ActionResult {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return ActionResult(ExecutionState.COMPLETED)
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
    }

    suspend fun tap(target: UiTarget): ActionResult {
        val node = findNode(target) ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val clickableNode = findClickableAncestor(node)
        if (clickableNode != null) {
            val clicked = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            clickableNode.recycle()
            if (node != clickableNode) {
                node.recycle()
            }
            if (clicked) {
                return ActionResult(ExecutionState.COMPLETED)
            }
        } else {
            node.recycle()
        }

        if (!bounds.isEmpty) {
            return dispatchTap(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    suspend fun longPress(target: UiTarget): ActionResult {
        val node = findNode(target) ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val longClickableNode = findLongClickableAncestor(node)
        if (longClickableNode != null) {
            val longClicked = longClickableNode.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            longClickableNode.recycle()
            if (node != longClickableNode) {
                node.recycle()
            }
            if (longClicked) {
                return ActionResult(ExecutionState.COMPLETED)
            }
        } else {
            node.recycle()
        }

        if (!bounds.isEmpty) {
            return dispatchSwipe(
                bounds.centerX().toFloat(),
                bounds.centerY().toFloat(),
                bounds.centerX().toFloat(),
                bounds.centerY().toFloat(),
                1000L
            )
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    suspend fun inputText(text: String, target: UiTarget): ActionResult {
        val node = findNode(target) ?: findFocusedOrEditableNode()
        if (node != null) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)

            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val textSet = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            node.recycle()

            if (textSet) {
                return ActionResult(ExecutionState.COMPLETED)
            }

            if (!bounds.isEmpty) {
                dispatchTap(bounds.centerX().toFloat(), bounds.centerY().toFloat())
            }
            return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
    }

    suspend fun scroll(forward: Boolean): ActionResult {
        val root = rootInActiveWindow
        if (root != null) {
            val scrollableNode = findScrollableNode(root)
            root.recycle()

            if (scrollableNode != null) {
                val action = if (forward) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                }
                val success = scrollableNode.performAction(action)
                scrollableNode.recycle()
                if (success) {
                    return ActionResult(ExecutionState.COMPLETED)
                }
            }
        }

        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()

        val startY = if (forward) height * 0.75f else height * 0.25f
        val endY = if (forward) height * 0.25f else height * 0.75f

        return dispatchSwipe(width / 2f, startY, width / 2f, endY, 300L)
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300L
    ): ActionResult {
        return dispatchSwipe(startX, startY, endX, endY, durationMs)
    }

    suspend fun pressBack(): ActionResult {
        val success = performGlobalAction(GLOBAL_ACTION_BACK)
        return if (success) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    suspend fun waitForStableScreen(timeoutMillis: Long = 5000L): Boolean {
        val startTime = System.currentTimeMillis()
        val quietWindowMs = 500L
        while (System.currentTimeMillis() - startTime < timeoutMillis) {
            val elapsedSinceLastEvent = System.currentTimeMillis() - lastEventTime
            if (elapsedSinceLastEvent >= quietWindowMs) {
                return true
            }
            kotlinx.coroutines.delay(100)
        }
        return false
    }

    private fun findNode(target: UiTarget): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val matches = mutableListOf<AccessibilityNodeInfo>()
        collectMatchingNodes(root, target, matches)
        root.recycle()

        if (matches.isEmpty()) return null
        val selectedIndex = target.index.coerceIn(0, matches.size - 1)
        val selected = matches[selectedIndex]

        for (i in matches.indices) {
            if (i != selectedIndex) {
                matches[i].recycle()
            }
        }
        return selected
    }

    private fun collectMatchingNodes(
        node: AccessibilityNodeInfo,
        target: UiTarget,
        results: MutableList<AccessibilityNodeInfo>
    ) {
        if (isNodeMatch(node, target)) {
            results.add(AccessibilityNodeInfo.obtain(node))
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                collectMatchingNodes(child, target, results)
                child.recycle()
            }
        }
    }

    private fun isNodeMatch(node: AccessibilityNodeInfo, target: UiTarget): Boolean {
        target.viewIdResourceName?.let { id ->
            val nodeResId = node.viewIdResourceName
            if (nodeResId == null || (!nodeResId.equals(id, ignoreCase = true) && !nodeResId.endsWith(":id/$id"))) {
                return false
            }
        }
        target.text?.let { text ->
            val nodeText = node.text?.toString()
            if (nodeText == null || !nodeText.contains(text, ignoreCase = true)) {
                return false
            }
        }
        target.contentDescription?.let { desc ->
            val nodeDesc = node.contentDescription?.toString()
            if (nodeDesc == null || !nodeDesc.contains(desc, ignoreCase = true)) {
                return false
            }
        }
        target.className?.let { clazz ->
            val nodeClass = node.className?.toString()
            if (nodeClass == null || !nodeClass.contains(clazz, ignoreCase = true)) {
                return false
            }
        }
        target.bounds?.let { bounds ->
            val nodeBounds = Rect()
            node.getBoundsInScreen(nodeBounds)
            if (!Rect.intersects(nodeBounds, bounds)) {
                return false
            }
        }
        return target.viewIdResourceName != null || target.text != null ||
                target.contentDescription != null || target.className != null || target.bounds != null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var curr: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
        while (curr != null) {
            if (curr.isClickable) {
                return curr
            }
            val parent = curr.parent
            curr.recycle()
            curr = parent
        }
        return null
    }

    private fun findLongClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var curr: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
        while (curr != null) {
            if (curr.isLongClickable) {
                return curr
            }
            val parent = curr.parent
            curr.recycle()
            curr = parent
        }
        return null
    }

    private fun findFocusedOrEditableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val result = findFocusedOrEditableRecursive(root)
        root.recycle()
        return result
    }

    private fun findFocusedOrEditableRecursive(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused && node.isEditable) {
            return AccessibilityNodeInfo.obtain(node)
        }
        if (node.isEditable) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                val found = findFocusedOrEditableRecursive(child)
                child.recycle()
                if (found != null) return found
            }
        }
        return null
    }

    private fun findScrollableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                val found = findScrollableNode(child)
                child.recycle()
                if (found != null) return found
            }
        }
        return null
    }

    private suspend fun dispatchTap(x: Float, y: Float): ActionResult = suspendCancellableCoroutine { cont ->
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 100)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(ActionResult(ExecutionState.COMPLETED))
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED))
            }
        }, null)

        if (!dispatched && cont.isActive) {
            cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE))
        }
    }

    private suspend fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 300L
    ): ActionResult = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(50L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(ActionResult(ExecutionState.COMPLETED))
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED))
            }
        }, null)

        if (!dispatched && cont.isActive) {
            cont.resume(ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE))
        }
    }
}
