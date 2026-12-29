package pl.pacek.pomiarar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.ar.core.ArCoreApk
import pl.pacek.pomiarar.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {
    private lateinit var b: ActivityMainBinding
    private var installRequested = false
    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startAr() else Toast.makeText(this, "Bez aparatu pomiar AR nie zadziała.", Toast.LENGTH_LONG).show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater); setContentView(b.root)
        b.btnStart.setOnClickListener { if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startAr() else camPerm.launch(Manifest.permission.CAMERA) }
        // bez "project": otwiera ostatni stan razem z wpisanymi już wymiarami
        b.btnLast.setOnClickListener { startActivity(Intent(this, PlanActivity::class.java)) }
        b.version.text = "wersja ${BuildConfig.VERSION_NAME}"
    }

    override fun onResume() { super.onResume(); checkArCore() }

    private fun checkArCore() {
        val av = ArCoreApk.getInstance().checkAvailability(this)
        b.arStatus.text = when {
            av.isTransient -> { b.arStatus.postDelayed({ checkArCore() }, 300); "sprawdzam ARCore…" }
            av.isSupported -> "ARCore: OK"
            else -> "Ten telefon nie obsługuje ARCore (Google Play Services for AR)."
        }
        b.btnStart.isEnabled = av.isSupported || av.isTransient
    }

    private fun startAr() {
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installRequested = true; return }
                ArCoreApk.InstallStatus.INSTALLED -> {}
                else -> {}
            }
        } catch (e: Exception) { Toast.makeText(this, "ARCore: ${e.message}", Toast.LENGTH_LONG).show(); return }
        startActivity(Intent(this, ArActivity::class.java))
    }
}
