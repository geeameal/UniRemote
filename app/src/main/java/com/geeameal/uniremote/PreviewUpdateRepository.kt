package com.geeameal.uniremote

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

internal class PreviewUpdateRepository(context: Context) {
    private val app = context.applicationContext
    private val api = "https://api.github.com/repos/geeameal/UniRemote/releases?per_page=50"
    private val releaseHosts = setOf("github.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    suspend fun check(): PreviewUpdate? = withContext(Dispatchers.IO) {
        check(BuildConfig.DEBUG)
        val releases = read(api, false, 2_097_152)
        val candidate = PreviewUpdatePolicy.newest(releases, BuildConfig.VERSION_CODE) ?: return@withContext null
        PreviewUpdatePolicy.manifest(read(candidate.manifestUrl, true, 16_384), candidate)
    }

    private fun open(url: String, asset: Boolean): HttpsURLConnection {
        var current = URL(url)
        repeat(6) {
            require(current.protocol == "https" && current.port in setOf(-1, 443) && current.userInfo == null)
            require(current.host in (if (asset) releaseHosts else setOf("api.github.com")))
            val conn = current.openConnection() as HttpsURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "UniRemote-development-update")
            conn.setRequestProperty("Accept", if (asset) "application/octet-stream" else "application/vnd.github+json")
            try {
                val status = conn.responseCode
                if (status == 200) return conn
                if (asset && status in setOf(301, 302, 303, 307, 308)) {
                    current = URL(current, conn.getHeaderField("Location") ?: error("Missing release redirect"))
                } else error("GitHub returned HTTP $status")
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
            conn.disconnect()
        }
        error("Too many release redirects")
    }

    private fun read(url: String, asset: Boolean, max: Int): String {
        val conn = open(url, asset)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= max) { "Update metadata too large" }
                    out.write(buffer, 0, n)
                }
            }
            return out.toString("UTF-8")
        } finally { conn.disconnect() }
    }

    suspend fun download(update: PreviewUpdate, progress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        require(BuildConfig.DEBUG && update.release.versionCode > BuildConfig.VERSION_CODE)
        val root = File(app.cacheDir, "preview-updates").apply { mkdirs() }
        val file = File.createTempFile("update-", ".apk", root)
        val deadline = android.os.SystemClock.elapsedRealtime() + 300_000L
        try {
            val md = MessageDigest.getInstance("SHA-256")
            val conn = open(update.release.apkUrl, true)
            var total = 0L
            try {
                conn.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(32_768)
                        var last = -1
                        while (true) {
                            coroutineContext.ensureActive()
                            require(android.os.SystemClock.elapsedRealtime() < deadline) { "Download timed out" }
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= update.release.size && total <= PreviewUpdatePolicy.MAX_APK_BYTES)
                            md.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                            val percent = (total * 100 / update.release.size).toInt()
                            if (percent != last) {
                                last = percent
                                withContext(Dispatchers.Main) { progress(percent) }
                            }
                        }
                    }
                }
            } finally { conn.disconnect() }
            check(total == update.release.size) { "APK size mismatch" }
            check(hex(md.digest()) == update.sha256) { "APK checksum mismatch" }
            validatePackage(file, update)
            root.listFiles()?.filter { it != file && it.isFile && it.name.startsWith("update-") }?.forEach { it.delete() }
            file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun validatePackage(file: File, update: PreviewUpdate) {
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error("Invalid APK")
        val installed = pm.getPackageInfo(app.packageName, flags)
        check(archive.packageName == app.packageName) { "Wrong app package" }
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        check(code == update.release.versionCode.toLong() && code > BuildConfig.VERSION_CODE)
        check(archive.versionName == "${update.release.versionName}-dev") { "Wrong build version" }
        val current = signers(installed)
        val incoming = signers(archive)
        check(current.isNotEmpty() && current == incoming) { "Update signer does not match installed app" }
    }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    fun requestInstall(context: Context, file: File) {
        check(BuildConfig.DEBUG && app.packageManager.canRequestPackageInstalls())
        require(file.parentFile?.canonicalFile == File(app.cacheDir, "preview-updates").canonicalFile && file.isFile)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.previewfiles", file)
        context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}
