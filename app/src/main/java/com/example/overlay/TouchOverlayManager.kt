package com.example.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.data.PreferencesManager
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay

private class OverlayLifecycleOwner : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    fun performRestore() {
        savedStateRegistryController.performRestore(null)
    }

    fun handleLifecycleEvent(event: Lifecycle.Event) {
        lifecycleRegistry.handleLifecycleEvent(event)
    }

    fun clear() {
        store.clear()
    }
}

class TouchOverlayManager(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private val prefs = PreferencesManager(appContext)
    private var onUnlockedCallback: (() -> Unit)? = null

    fun setOnUnlockedListener(callback: () -> Unit) {
        onUnlockedCallback = callback
    }

    fun isShowing(): Boolean = overlayView != null

    fun canDrawOverlays(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(appContext)
        } else {
            true
        }
    }

    fun showOverlay(): Boolean {
        if (overlayView != null) return true
        if (!canDrawOverlays()) return false

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val owner = OverlayLifecycleOwner().apply {
            performRestore()
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            handleLifecycleEvent(Lifecycle.Event.ON_START)
            handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        val composeView = ComposeView(appContext).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                MyApplicationTheme(amoledBlack = prefs.amoledMode) {
                    TouchOverlayContent(
                        dimLevel = prefs.dimLevel,
                        unlockMode = prefs.unlockMode,
                        amoledMode = prefs.amoledMode,
                        onUnlock = {
                            hideOverlay()
                            onUnlockedCallback?.invoke()
                        }
                    )
                }
            }
        }

        return try {
            windowManager.addView(composeView, layoutParams)
            overlayView = composeView
            lifecycleOwner = owner
            true
        } catch (e: Exception) {
            e.printStackTrace()
            owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            owner.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            owner.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            owner.clear()
            false
        }
    }

    fun hideOverlay() {
        val view = overlayView
        val owner = lifecycleOwner
        overlayView = null
        lifecycleOwner = null

        if (view != null) {
            try {
                view.disposeComposition()
                windowManager.removeView(view)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        if (owner != null) {
            try {
                owner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                owner.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                owner.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
                owner.clear()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}

@Composable
fun TouchOverlayContent(
    dimLevel: Float,
    unlockMode: String,
    amoledMode: Boolean = true,
    onUnlock: () -> Unit
) {
    var tapCount by remember { mutableIntStateOf(0) }
    var showUnlockPill by remember { mutableStateOf(false) }
    var pixelShiftStep by remember { mutableIntStateOf(0) }

    LaunchedEffect(tapCount) {
        if (tapCount > 0) {
            delay(1500)
            tapCount = 0
        }
    }

    LaunchedEffect(showUnlockPill) {
        if (showUnlockPill) {
            delay(3000)
            showUnlockPill = false
        }
    }

    // Subtle pixel-shift every 30s in AMOLED mode to prevent Samsung OLED burn-in
    LaunchedEffect(amoledMode) {
        if (amoledMode) {
            while (true) {
                delay(30_000L)
                pixelShiftStep = (pixelShiftStep + 1) % 8
            }
        } else {
            pixelShiftStep = 0
        }
    }

    val targetShiftX = if (amoledMode) {
        when (pixelShiftStep) {
            1, 2 -> 14.dp
            3, 4 -> 0.dp
            5, 6 -> (-14).dp
            else -> 0.dp
        }
    } else 0.dp

    val targetShiftY = if (amoledMode) {
        when (pixelShiftStep) {
            2, 3 -> (-12).dp
            4, 5 -> 8.dp
            6, 7 -> (-6).dp
            else -> 0.dp
        }
    } else 0.dp

    val shiftX by animateDpAsState(targetValue = targetShiftX, label = "amoled_shift_x")
    val shiftY by animateDpAsState(targetValue = targetShiftY, label = "amoled_shift_y")

    val effectiveAlpha = dimLevel.coerceIn(0.3f, 1.0f)
    val backgroundColor = Color.Black.copy(alpha = effectiveAlpha)

    val pillAlpha by animateFloatAsState(
        targetValue = when {
            showUnlockPill -> 0.95f
            amoledMode -> 0.18f
            else -> 0.35f
        },
        label = "pill_alpha"
    )

    val pillContainerColor = if (amoledMode) {
        Color(0xFF0A0A0A)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    }
    val pillContentColor = if (amoledMode) {
        Color(0xFFB8B8B8)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pillBorder = if (amoledMode) {
        BorderStroke(1.dp, Color(0xFF262626))
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .pointerInput(unlockMode) {
                detectTapGestures(
                    onTap = {
                        showUnlockPill = true
                        if (unlockMode == "double_tap") {
                            tapCount++
                            if (tapCount >= 2) {
                                onUnlock()
                            }
                        }
                    },
                    onLongPress = {
                        if (unlockMode == "long_press") {
                            onUnlock()
                        }
                    }
                )
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .padding(bottom = 72.dp)
                .offset(x = shiftX, y = shiftY)
                .alpha(pillAlpha),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = pillContainerColor,
                border = pillBorder,
                tonalElevation = if (amoledMode) 0.dp else 8.dp,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .combinedClickable(
                        onClick = {
                            showUnlockPill = true
                            if (unlockMode == "double_tap") {
                                tapCount++
                                if (tapCount >= 2) {
                                    onUnlock()
                                }
                            }
                        },
                        onLongClick = {
                            if (unlockMode == "long_press") {
                                onUnlock()
                            }
                        }
                    )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Unlock Touch Protection",
                        tint = pillContentColor
                    )
                    Text(
                        text = if (unlockMode == "double_tap") "Double-tap to unlock" else "Hold to unlock",
                        style = MaterialTheme.typography.bodyMedium,
                        color = pillContentColor
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (amoledMode) "AMOLED Touch Protection Active" else "Touch Protection Active",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = if (amoledMode) 0.55f else 0.7f)
            )
        }
    }
}
