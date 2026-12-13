package io.github.kosni68.xlseditor

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.kosni68.xlseditor.core.CompatScenario
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Apache POI on a real Android runtime (no java.awt, other XML parsers, the device's
 * class loading): edits, saves and reopens .xls and .xlsx files, including encrypted ones.
 * The same scenario runs on the JVM in :core with Android-only classes.
 */
@RunWith(AndroidJUnit4::class)
class PoiOnDeviceTest {
    @Test
    fun workbooksRoundTrip() {
        XlsEditorApplication.configureLibraries()
        val report = CompatScenario.run()
        Log.i("PoiOnDeviceTest", report)
    }
}
