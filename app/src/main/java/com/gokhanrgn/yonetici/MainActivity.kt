package com.gokhanrgn.yonetici

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

private data class Uygulama(
    val ad: String,
    val paket: String,
    val surum: String,
    val kurulum: Long,
    val boyut: Long,
    val sistem: Boolean,
    val dosyalar: List<File>,
    val bilgi: ApplicationInfo,
    val izinler: List<String>, // verilmiş hassas izinler
)

private val HASSAS = linkedMapOf(
    Manifest.permission.CAMERA to "Kamera",
    Manifest.permission.RECORD_AUDIO to "Mikrofon",
    Manifest.permission.ACCESS_FINE_LOCATION to "Konum",
    Manifest.permission.ACCESS_COARSE_LOCATION to "Konum",
    Manifest.permission.READ_CONTACTS to "Kişiler",
    Manifest.permission.READ_SMS to "SMS",
    Manifest.permission.READ_CALL_LOG to "Arama kaydı",
    Manifest.permission.READ_CALENDAR to "Takvim",
)

class MainActivity : Activity() {
    private var tumu = listOf<Uygulama>()
    private var gorunen = listOf<Uygulama>()
    private var yedeklenecek: Uygulama? = null

    private lateinit var ozet: TextView
    private lateinit var cubuk: ProgressBar
    private lateinit var arama: EditText
    private lateinit var siralama: Spinner
    private lateinit var izinSecimi: Spinner
    private lateinit var sistemKutusu: CheckBox
    private val liste = Liste()

    private val izinAdlari = listOf("Tüm uygulamalar") + HASSAS.values.distinct().map { "İzinli: $it" }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun boyutYaz(n: Long) = Formatter.formatShortFileSize(this, n)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ust = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(4))
        }
        ozet = TextView(this)
        cubuk = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        arama = EditText(this).apply { hint = "Uygulama ara"; isSingleLine = true }
        siralama = secim(listOf("Ada göre", "Boyuta göre", "Kurulum tarihine göre"))
        izinSecimi = secim(izinAdlari)
        sistemKutusu = CheckBox(this).apply {
            text = "Sistem uygulamalarını göster"
            setOnCheckedChangeListener { _, _ -> suz() }
        }
        listOf(ozet, cubuk, arama, siralama, izinSecimi, sistemKutusu).forEach { ust.addView(it) }
        arama.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = suz()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val gorunum = ListView(this).apply {
            adapter = liste
            setOnItemClickListener { _, _, i, _ -> ayrinti(gorunen[i]) }
        }
        kok.addView(ust)
        kok.addView(gorunum, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(kok)
        if (Build.VERSION.SDK_INT >= 30) {
            kok.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                WindowInsets.CONSUMED
            }
        }
        ozet.text = "Uygulamalar yükleniyor..."
    }

    // Kaldırma ekranından dönünce liste yenilenir
    override fun onResume() {
        super.onResume()
        thread {
            val sonuc = oku()
            runOnUiThread { tumu = sonuc; suz() }
        }
    }

    private fun secim(ogeler: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, ogeler)
        minimumHeight = dp(44)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = suz()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun oku(): List<Uygulama> =
        packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS).mapNotNull { p: PackageInfo ->
            val a = p.applicationInfo ?: return@mapNotNull null
            val dosyalar = (listOf(a.sourceDir) + (a.splitSourceDirs?.toList() ?: emptyList())).map { File(it) }
            val verilen = p.requestedPermissions.orEmpty().filterIndexed { i, _ ->
                val bayrak = p.requestedPermissionsFlags?.getOrNull(i) ?: 0
                bayrak and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            }
            Uygulama(
                ad = a.loadLabel(packageManager).toString(),
                paket = p.packageName,
                surum = p.versionName ?: "-",
                kurulum = p.firstInstallTime,
                boyut = dosyalar.sumOf { it.length() },
                sistem = a.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                dosyalar = dosyalar,
                bilgi = a,
                izinler = verilen.mapNotNull { HASSAS[it] }.distinct(),
            )
        }

    private fun suz() {
        if (!::sistemKutusu.isInitialized) return
        val aranan = arama.text.toString().trim()
        val izin = izinAdlari[izinSecimi.selectedItemPosition.coerceAtLeast(0)].removePrefix("İzinli: ")
        val yerel = Locale("tr", "TR")
        val kelime = aranan.lowercase(yerel)
        val secilen = tumu.filter {
            (sistemKutusu.isChecked || !it.sistem) &&
                (izinSecimi.selectedItemPosition <= 0 || izin in it.izinler) &&
                (it.ad.lowercase(yerel).contains(kelime) || it.paket.contains(aranan, true))
        }
        gorunen = when (siralama.selectedItemPosition) {
            1 -> secilen.sortedByDescending { it.boyut }
            2 -> secilen.sortedByDescending { it.kurulum }
            else -> secilen.sortedBy { it.ad.lowercase(yerel) }
        }
        val disk = StatFs(Environment.getDataDirectory().path)
        val dolu = disk.totalBytes - disk.availableBytes
        cubuk.progress = (dolu * 1000 / disk.totalBytes.coerceAtLeast(1)).toInt()
        ozet.text = "Depolama: ${boyutYaz(dolu)} / ${boyutYaz(disk.totalBytes)}\n" +
            "${gorunen.size} uygulama, APK toplamı ${boyutYaz(gorunen.sumOf { it.boyut })}"
        liste.notifyDataSetChanged()
    }

    // Satırlardaki çubuk, boyutu listedeki en büyük uygulamaya göre gösterir
    private inner class Liste : BaseAdapter() {
        override fun getCount() = gorunen.size
        override fun getItem(i: Int) = gorunen[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, eski: View?, ust: ViewGroup?): View {
            val u = gorunen[i]
            val satir = eski as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                addView(ImageView(context), LinearLayout.LayoutParams(dp(40), dp(40)))
                val metin = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    addView(TextView(context).apply { textSize = 16f })
                    addView(TextView(context).apply { textSize = 12f; alpha = 0.7f })
                    addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 })
                }
                addView(metin, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val metin = satir.getChildAt(1) as LinearLayout
            (satir.getChildAt(0) as ImageView).setImageDrawable(u.bilgi.loadIcon(packageManager))
            (metin.getChildAt(0) as TextView).text = u.ad
            (metin.getChildAt(1) as TextView).text =
                "${boyutYaz(u.boyut)} • ${u.surum}" +
                    if (u.izinler.isEmpty()) "" else "\n${u.izinler.joinToString(", ")}"
            val enBuyuk = gorunen.maxOf { it.boyut }.coerceAtLeast(1)
            (metin.getChildAt(2) as ProgressBar).progress = (u.boyut * 1000 / enBuyuk).toInt()
            return satir
        }
    }

    private fun ayrinti(u: Uygulama) {
        val tarih = DateFormat.getDateInstance().format(Date(u.kurulum))
        val metin = "Paket: ${u.paket}\nSürüm: ${u.surum}\nKurulum: $tarih\nAPK boyutu: ${boyutYaz(u.boyut)}\n" +
            "Verilen hassas izinler: ${u.izinler.joinToString(", ").ifEmpty { "yok" }}"
        AlertDialog.Builder(this)
            .setTitle(u.ad)
            .setMessage(metin)
            .setPositiveButton("APK yedekle") { _, _ -> yedekSor(u) }
            .setNeutralButton("Ayarlar") { _, _ -> ac(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, u) }
            .apply { if (!u.sistem) setNegativeButton("Kaldır") { _, _ -> ac(Intent.ACTION_DELETE, u) } }
            .show()
    }

    private fun ac(eylem: String, u: Uygulama) {
        runCatching { startActivity(Intent(eylem, Uri.fromParts("package", u.paket, null))) }
            .onFailure { bildir("Ekran açılamadı") }
    }

    private fun yedekSor(u: Uygulama) {
        yedeklenecek = u
        // Parçalı (split) uygulamalar tek .apks arşivi olarak kaydedilir
        val uzanti = if (u.dosyalar.size > 1) "apks" else "apk"
        val niyet = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "${u.paket}-${u.surum}.$uzanti".replace('/', '_'))
        runCatching { startActivityForResult(niyet, 1) }.onFailure { bildir("Dosya seçici bulunamadı") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val hedef = data?.data ?: return
        val u = yedeklenecek ?: return
        if (requestCode != 1 || resultCode != RESULT_OK) return
        bildir("Yedekleniyor...")
        thread {
            val sonuc = runCatching {
                contentResolver.openOutputStream(hedef)!!.use { cikis ->
                    if (u.dosyalar.size == 1) {
                        u.dosyalar[0].inputStream().use { it.copyTo(cikis) }
                    } else {
                        ZipOutputStream(cikis).use { zip ->
                            for (dosya in u.dosyalar) {
                                zip.putNextEntry(ZipEntry(dosya.name))
                                dosya.inputStream().use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
            }
            runOnUiThread { bildir(if (sonuc.isSuccess) "Yedek kaydedildi" else "Yedek alınamadı") }
        }
    }

    private fun bildir(mesaj: String) = Toast.makeText(this, mesaj, Toast.LENGTH_SHORT).show()
}
