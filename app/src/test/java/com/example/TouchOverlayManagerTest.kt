package com.example

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.overlay.TouchOverlayManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TouchOverlayManagerTest {

    @Test
    fun `showOverlay succeeds without ViewTreeLifecycleOwner crash when overlay permission is granted`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        ShadowSettings.setCanDrawOverlays(true)

        val overlayManager = TouchOverlayManager(context)
        val shown = overlayManager.showOverlay()

        assertTrue("Expected showOverlay() to succeed when permission is granted", shown)
        assertTrue("Expected overlay to be showing", overlayManager.isShowing())

        overlayManager.hideOverlay()
        assertFalse("Expected overlay to be hidden", overlayManager.isShowing())
    }

    @Test
    fun `showOverlay returns false when overlay permission is denied`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ShadowSettings.setCanDrawOverlays(false)
            val overlayManager = TouchOverlayManager(context)
            val shown = overlayManager.showOverlay()
            assertFalse("Expected showOverlay() to return false without overlay permission", shown)
            assertFalse("Expected overlay not to be showing", overlayManager.isShowing())
        }
    }
}
