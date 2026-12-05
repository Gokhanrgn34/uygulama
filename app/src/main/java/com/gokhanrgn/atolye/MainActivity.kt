package com.gokhanrgn.atolye

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var zip: ByteArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        val kok = FrameLayout(this)
        kok.addView(web)
        setContentView(kok)
        // Android 15 kenardan kenara ekran: çubuklar ve klavye kadar boşluk bırak
        if (Build.VERSION.SDK_INT >= 30) {
            kok.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            // Uygulama dışındaki bağlantılara gidilmez
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
        }
        web.addJavascriptInterface(Kopru(), "Android")
        val html = assets.open("index.html").bufferedReader().use { it.readText() }
        web.loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "utf-8", null)
    }

    inner class Kopru {
        // Kullanıcı kayıt yerini sistem penceresinden seçer
        @JavascriptInterface
        fun zipKaydet(base64: String) {
            val veri = Base64.decode(base64, Base64.DEFAULT)
            runOnUiThread {
                zip = veri
                val niyet = Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip")
                    .putExtra(Intent.EXTRA_TITLE, "proje.zip")
                startActivityForResult(niyet, 1)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val hedef = data?.data
        val veri = zip
        if (requestCode != 1 || resultCode != RESULT_OK || hedef == null || veri == null) return
        val tamam = runCatching { contentResolver.openOutputStream(hedef)!!.use { it.write(veri) } }.isSuccess
        Toast.makeText(this, if (tamam) "ZIP kaydedildi" else "ZIP kaydedilemedi", Toast.LENGTH_LONG).show()
        zip = null
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
