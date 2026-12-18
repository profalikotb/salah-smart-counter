package com.alikotb.salahcounter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings as SysSettings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.alikotb.salahcounter.data.CalibrationStore
import com.alikotb.salahcounter.data.HistoryStore
import com.alikotb.salahcounter.data.PrayerType
import com.alikotb.salahcounter.data.Settings
import com.alikotb.salahcounter.ui.AppRoot
import com.alikotb.salahcounter.ui.AppActions
import java.io.File

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = Settings(this)
        val history = HistoryStore(this)
        val calibrations = CalibrationStore(this)
        val calibration = CalibrationController(applicationContext)

        val actions = object : AppActions {
            override fun startPrayer(prayer: PrayerType, rakahs: Int) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)   // optional: service still runs if denied
                }
                PrayerService.start(this@MainActivity, prayer, rakahs)
            }
            override fun stopPrayer() = PrayerService.stop(this@MainActivity)
            override fun keepScreenOn(on: Boolean) {
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            override fun share(file: File, mime: String) {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
            }
            override fun openBatterySettings() {
                val i = Intent(SysSettings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
                startActivity(i)
            }
        }
        setContent { AppRoot(settings, history, calibrations, calibration, actions) }
    }
}
