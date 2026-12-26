package com.fileflow.studio

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflinePrivacyAndLaunchTest {

    @Test
    fun `manifest allows only CAMERA plus documented optional model download permissions and allowBackup is false`() {
        val context = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val permissions = pkgInfo.requestedPermissions?.toList() ?: emptyList()
        val appPermissions = permissions
            .filterNot { it.endsWith("DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }
            .toSet()

        // INTERNET & ACCESS_NETWORK_STATE are documented in AndroidManifest.xml, Settings, and README.md
        // solely for optional, user-initiated AI model downloads/updates — never core features or inference.
        val allowed = setOf(
            "android.permission.CAMERA",
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
        )
        assertEquals("Unexpected permissions declared in manifest: $appPermissions", allowed, appPermissions)

        val appInfo = pm.getApplicationInfo(context.packageName, 0)
        assertEquals(
            "allowBackup must be disabled for strict offline privacy",
            0,
            appInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP,
        )
        assertEquals("com.fileflow.studio", context.packageName)
    }

    @Test
    fun `bundled english OCR asset exists and is non-empty`() {
        val context = ApplicationProvider.getApplicationContext<FileFlowApp>()
        val bytes = context.assets.open("tessdata/eng.traineddata").use { it.readBytes() }
        assertTrue("Expected bundled eng.traineddata (> 1 MB), got ${bytes.size}", bytes.size > 1_000_000)
    }

    @Test
    fun `MainActivity launches cleanly offline without crash`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        assertFalse(activity.isFinishing)
    }
}
