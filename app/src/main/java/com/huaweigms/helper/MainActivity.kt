package com.huaweigms.helper

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var tvDeviceInfo: TextView
    private lateinit var tvVerdict: TextView
    private lateinit var cardStatus: View
    private lateinit var tvDownloadStatus: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var downloadButtons: List<MaterialButton>

    private var pendingApkFile: File? = null

    companion object {
        private const val MICROG_API = "https://api.github.com/repos/microg/GmsCore/releases/latest"
        private const val AURORA_API = "https://gitlab.com/api/v4/projects/AuroraOSS%2FAuroraStore/releases"
        private const val GBOX_URL = "https://gboxlab.com/"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvDeviceInfo = findViewById(R.id.tvDeviceInfo)
        tvVerdict = findViewById(R.id.tvVerdict)
        cardStatus = findViewById(R.id.cardStatus)
        tvDownloadStatus = findViewById(R.id.tvDownloadStatus)
        progressBar = findViewById(R.id.progressBar)

        val btnAurora = findViewById<MaterialButton>(R.id.btnAurora)
        val btnGbox = findViewById<MaterialButton>(R.id.btnGbox)
        val btnMicrogServices = findViewById<MaterialButton>(R.id.btnMicrogServices)
        val btnMicrogCompanion = findViewById<MaterialButton>(R.id.btnMicrogCompanion)
        val btnMicrogSettings = findViewById<MaterialButton>(R.id.btnMicrogSettings)
        val btnMicrogPerms = findViewById<MaterialButton>(R.id.btnMicrogPerms)
        val btnBattery = findViewById<MaterialButton>(R.id.btnBattery)

        downloadButtons = listOf(btnAurora, btnMicrogServices, btnMicrogCompanion)

        loadDeviceDiagnostics()

        btnAurora.setOnClickListener { startAuroraDownload() }
        btnGbox.setOnClickListener { openUrl(GBOX_URL) }
        btnMicrogServices.setOnClickListener {
            startMicrogDownload("com.google.android.gms-", "microG Services (HW)")
        }
        btnMicrogCompanion.setOnClickListener {
            startMicrogDownload("com.android.vending-", "microG Companion (HW)")
        }
        btnMicrogSettings.setOnClickListener { openMicrogSelfCheck() }
        btnMicrogPerms.setOnClickListener { openMicrogPermissions() }
        btnBattery.setOnClickListener { openBatterySettings() }
    }

    override fun onResume() {
        super.onResume()
        val file = pendingApkFile
        if (file != null && file.exists() && packageManager.canRequestPackageInstalls()) {
            pendingApkFile = null
            installApk(file)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun getProp(prop: String): String {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("getprop", prop))
            process.inputStream.bufferedReader().use { it.readText().trim() }
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseVersion(raw: String): Pair<Int, Int>? {
        val m = Regex("""(\d+)\.(\d+)""").find(raw) ?: return null
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    private fun loadDeviceDiagnostics() {
        val marketName = getProp("ro.product.marketname")
        val model = if (marketName.isNotEmpty()) "$marketName (${Build.MODEL})" else Build.MODEL
        val androidVer = Build.VERSION.RELEASE
        val emuiRaw = getProp("ro.build.version.emui").ifEmpty { "Не определена" }
        val harmonyRaw = getProp("hw_sc.build.platform.version")

        val infoLines = buildString {
            append("Модель: $model\n")
            append("Android: $androidVer\n")
            append("EMUI: $emuiRaw")
            if (harmonyRaw.isNotEmpty()) {
                append("\nHarmonyOS: $harmonyRaw")
            }
        }
        tvDeviceInfo.text = infoLines

        val emuiVer = parseVersion(emuiRaw)
        val harmonyVer = parseVersion(harmonyRaw)

        val nativeSupported = (harmonyVer != null && (harmonyVer.first > 3 || (harmonyVer.first == 3 && harmonyVer.second >= 1))) ||
            (emuiVer != null && (emuiVer.first > 13 || (emuiVer.first == 13 && emuiVer.second >= 1)))

        if (nativeSupported) {
            tvVerdict.text = "Рекомендация: поддерживается нативный microG (HW) + Aurora Store"
            tvVerdict.setTextColor(Color.parseColor("#4CAF50"))
        } else if (emuiVer != null) {
            tvVerdict.text = "Рекомендация: EMUI ниже 13.1 — нет подмены подписи. Используй GBox + Aurora Store"
            tvVerdict.setTextColor(Color.parseColor("#FFB300"))
        } else {
            tvVerdict.text = "Рекомендация: версия EMUI не определена — проверь совместимость вручную"
            tvVerdict.setTextColor(Color.parseColor("#FFB300"))
        }
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        downloadButtons.forEach { it.isEnabled = enabled }
    }

    private fun showStatus(text: String, progress: Int? = null) {
        cardStatus.visibility = View.VISIBLE
        tvDownloadStatus.text = text
        if (progress == null) {
            progressBar.isIndeterminate = true
        } else {
            progressBar.isIndeterminate = false
            progressBar.progress = progress
        }
    }

    private fun startMicrogDownload(prefix: String, label: String) {
        scope.launch {
            setButtonsEnabled(false)
            showStatus("Ищу последнюю версию $label на GitHub...")
            try {
                val (fileName, downloadUrl, expectedSize) = withContext(Dispatchers.IO) {
                    val json = JSONObject(fetchText(MICROG_API))
                    val assets = json.getJSONArray("assets")
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.getString("name")
                        if (name.startsWith(prefix) && name.endsWith("-hw.apk")) {
                            return@withContext Triple(
                                name,
                                a.getString("browser_download_url"),
                                a.optLong("size", 0L)
                            )
                        }
                    }
                    throw RuntimeException("Файл $prefix*-hw.apk не найден в последнем релизе")
                }

                val file = downloadApk(downloadUrl, fileName, expectedSize)
                showStatus("Готово: $fileName", 100)
                installApk(file)
            } catch (e: Exception) {
                showStatus("Ошибка: ${e.message}", 0)
                Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                setButtonsEnabled(true)
            }
        }
    }

    private fun startAuroraDownload() {
        scope.launch {
            setButtonsEnabled(false)
            showStatus("Ищу последнюю версию Aurora Store на GitLab...")
            try {
                val (fileName, downloadUrl) = withContext(Dispatchers.IO) {
                    val releases = JSONArray(fetchText(AURORA_API))
                    if (releases.length() == 0) {
                        throw RuntimeException("Список релизов Aurora Store пуст")
                    }
                    val latest = releases.getJSONObject(0)
                    val tag = latest.optString("tag_name", "latest")
                    val candidates = mutableListOf<Pair<String, String>>()

                    val links = latest.optJSONObject("assets")?.optJSONArray("links")
                    if (links != null) {
                        for (i in 0 until links.length()) {
                            val link = links.getJSONObject(i)
                            val url = link.optString("direct_asset_url").ifEmpty { link.optString("url") }
                            val name = link.optString("name").ifEmpty { url.substringAfterLast('/') }
                            if (url.endsWith(".apk") || name.endsWith(".apk")) {
                                candidates.add(name to url)
                            }
                        }
                    }

                    if (candidates.isEmpty()) {
                        val desc = latest.optString("description", "")
                        val regex = Regex("""\[([^\]]+\.apk)\]\((/uploads/[^)]+\.apk)\)""")
                        for (m in regex.findAll(desc)) {
                            val name = m.groupValues[1]
                            val relPath = m.groupValues[2]
                            candidates.add(name to "https://gitlab.com/-/project/6922885$relPath")
                        }
                    }

                    if (candidates.isEmpty()) {
                        throw RuntimeException("APK не найден в релизе $tag")
                    }

                    val chosen = candidates.firstOrNull { it.first.contains("-hw-", ignoreCase = true) }
                        ?: candidates.firstOrNull { !it.first.contains("preload", ignoreCase = true) }
                        ?: candidates.first()

                    val finalName = if (chosen.first.endsWith(".apk")) chosen.first else "AuroraStore-$tag.apk"
                    finalName to chosen.second
                }

                val file = downloadApk(downloadUrl, fileName, 0L)
                showStatus("Готово: $fileName", 100)
                installApk(file)
            } catch (e: Exception) {
                showStatus("Ошибка: ${e.message}", 0)
                Toast.makeText(this@MainActivity, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                setButtonsEnabled(true)
            }
        }
    }

    private fun openConnection(urlStr: String): HttpURLConnection {
        var currentUrl = urlStr
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Huawei-GMS-Helper-Android/1.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                    ?: throw RuntimeException("Пустой редирект ($code)")
                conn.disconnect()
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw RuntimeException("HTTP ошибка $code")
            }
        }
        throw RuntimeException("Слишком много редиректов")
    }

    private fun fetchText(urlStr: String): String {
        val conn = openConnection(urlStr)
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadApk(urlStr: String, fileName: String, expectedSize: Long): File =
        withContext(Dispatchers.IO) {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
            if (!dir.exists()) dir.mkdirs()

            val targetFile = File(dir, fileName)
            if (targetFile.exists() && expectedSize > 0L && targetFile.length() == expectedSize) {
                return@withContext targetFile
            }

            val partFile = File(dir, "$fileName.part")
            val conn = openConnection(urlStr)
            try {
                val totalBytes = conn.contentLengthLong.takeIf { it > 0 } ?: expectedSize
                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(32768)
                        var downloaded = 0L
                        var lastUpdate = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastUpdate > 150) {
                                lastUpdate = now
                                val mbDone = downloaded / (1024.0 * 1024.0)
                                val pct = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else null
                                val text = if (totalBytes > 0) {
                                    val mbTotal = totalBytes / (1024.0 * 1024.0)
                                    String.format("Скачивание %s: %.1f / %.1f МБ (%d%%)", fileName, mbDone, mbTotal, pct ?: 0)
                                } else {
                                    String.format("Скачивание %s: %.1f МБ", fileName, mbDone)
                                }
                                withContext(Dispatchers.Main) { showStatus(text, pct) }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                partFile.delete()
                throw e
            } finally {
                conn.disconnect()
            }

            if (expectedSize > 0L && partFile.length() != expectedSize) {
                partFile.delete()
                throw RuntimeException("Файл скачался не полностью")
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            targetFile
        }

    private fun installApk(file: File) {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingApkFile = file
            Toast.makeText(
                this,
                "Разреши установку неизвестных приложений для Huawei GMS Helper и вернись назад",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        val apkUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMicrogSelfCheck() {
        try {
            val intent = Intent().apply {
                component = ComponentName(
                    "com.google.android.gms",
                    "org.microg.gms.ui.SettingsActivity"
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "microG Services ещё не установлен", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMicrogPermissions() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:com.google.android.gms")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "microG Services не найден", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}
