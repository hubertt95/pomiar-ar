package pl.pacek.pomiarar

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.File

/** Rzut, wymiary, model 3D i eksport – aplikacja webowa wbudowana w apkę (offline, bez przeglądarki). */
class PlanActivity : AppCompatActivity() {
    private lateinit var web: WebView
    /** true dopiero, gdy strona potwierdzi zapis pomiaru; wcześniej odtworzenie ekranu ponawia import */
    @Volatile private var imported = false
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { u -> fileCb?.onReceiveValue(if (u != null) arrayOf(u) else null); fileCb = null }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this); setContentView(web); web.fitsSystemWindows = true
        val loader = WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web.settings.javaScriptEnabled = true; web.settings.domStorageEnabled = true
        web.addJavascriptInterface(Bridge(), "PacekAndroid")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? = loader.shouldInterceptRequest(r.url)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean { Log.i("PacekPlan", "${m.message()} @${m.lineNumber()}"); return true }
            override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean { fileCb?.onReceiveValue(null); fileCb = cb; pick.launch("*/*"); return true }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() { finish() } })
        imported = savedInstanceState?.getBoolean("imported") ?: false
        val project = if (!imported) intent.getStringExtra("project") else null // po imporcie nie nadpisujemy wpisanych wymiarów
        web.loadUrl(if (project != null) Export.importUrl(JSONObject(project)) else Export.WEB_URL)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putBoolean("imported", imported) }

    inner class Bridge {
        @JavascriptInterface fun imported() { imported = true }
        @JavascriptInterface fun startAr() { runOnUiThread { startActivity(Intent(this@PlanActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish() } }
        @JavascriptInterface fun saveFile(name: String, text: String, mime: String) { runOnUiThread { save(name.replace('/', '_'), text, mime) } }
    }

    private fun save(name: String, text: String, mime: String) {
        try {
            var saved = false
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream"); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pacek") }
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)?.let { u -> contentResolver.openOutputStream(u)?.use { it.write(text.toByteArray()); saved = true } }
            }
            if (saved) Toast.makeText(this, "Zapisano w Pobrane/Pacek: $name", Toast.LENGTH_LONG).show()
            val dir = File(cacheDir, "eksport").apply { mkdirs() }; val f = File(dir, name); f.writeText(text)
            val u = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Wyślij $name"))
        } catch (e: Exception) { Toast.makeText(this, "Nie udało się zapisać: ${e.message}", Toast.LENGTH_LONG).show() }
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }
}
