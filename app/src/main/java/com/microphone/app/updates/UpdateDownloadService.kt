package com.microphone.app.updates

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.android.apksig.ApkVerifier
import com.microphone.app.BuildConfig
import com.microphone.app.MainActivity
import com.microphone.app.NotificationChannels
import com.microphone.app.R
import com.microphone.app.data.localizedBaseContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

class UpdateDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean(false)
    private var job: Job? = null
    private lateinit var info: UpdateInfo

    @Volatile
    private var currentCall: Call? = null

    @Volatile
    private var finished = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(localizedBaseContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    fun cancelDownload() {
        cancelled.set(true)
        currentCall?.cancel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelDownload()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        val raw = intent?.getStringExtra(EXTRA_INFO) ?: run { stopSelf(); return START_NOT_STICKY }
        info = runCatching { UpdateInfo.parse(raw) }.getOrNull() ?: run { stopSelf(); return START_NOT_STICKY }
        NotificationChannels.ensure(this)
        active = this
        finished = false
        Updates.publish(UpdateState.Downloading(info, UpdateStage.PREPARING, -1))
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(UpdateStage.PREPARING, -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.isSuccess
        if (!started) {
            Updates.publish(UpdateState.Failed("download", info))
            active = null
            stopSelf()
            return START_NOT_STICKY
        }
        job = scope.launch { runDownload() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (!finished && job?.isActive == true && ::info.isInitialized) {
            cancelDownload()
            Updates.publish(UpdateState.Available(info))
        }
        if (active === this) active = null
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runDownload() {
        val dir = File(cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "Microphone-${info.versionName}.apk")
        val partial = File(dir, target.name + ".part")
        try {
            partial.delete()
            target.delete()
            updateState(UpdateStage.PREPARING, -1)
            downloadPart(partial)
            checkActive()
            if (partial.length() != info.size) throw MicUpdateException()
            updateState(UpdateStage.VERIFYING, -1)
            if (!sha256(partial).equals(info.sha256, ignoreCase = true)) throw MicUpdateException()
            verifyApk(partial)
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            checkActive()
            if (!packageManager.canRequestPackageInstalls()) {
                Updates.publish(UpdateState.Failed("permission", info))
            } else {
                install(target)
            }
            finished = true
        } catch (_: CancellationException) {
            Updates.publish(UpdateState.Available(info))
        } catch (_: MicUpdateException) {
            Updates.publish(UpdateState.Failed("verify", info))
        } catch (_: Throwable) {
            Updates.publish(UpdateState.Failed("download", info))
        } finally {
            runCatching { partial.delete() }
            finished = true
            withContext(Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun downloadPart(partial: File) {
        var url = info.apkUrl.toHttpUrlOrNull() ?: throw MicUpdateException()
        var redirects = 0
        while (true) {
            if (++redirects > 6 || !UpdateHttp.trusted(url, redirects > 1)) throw MicUpdateException()
            checkActive()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Microphone/${BuildConfig.VERSION_NAME} (Android)")
                .header("Accept", "application/vnd.android.package-archive")
                .header("Accept-Encoding", "identity")
                .build()
            val call = UpdateHttp.client.newCall(req)
            currentCall = call
            val resp = try { call.execute() } catch (e: IOException) {
                currentCall = null
                if (cancelled.get()) throw CancellationException()
                throw e
            }
            try {
                if (resp.isRedirect) {
                    val loc = resp.header("Location") ?: throw MicUpdateException()
                    url = url.resolve(loc) ?: throw MicUpdateException()
                    continue
                }
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val body = resp.body ?: throw MicUpdateException()
                var written = 0L
                var lastPct = -2
                partial.outputStream().use { out ->
                    body.byteStream().use { inp ->
                        val buf = ByteArray(65_536)
                        while (true) {
                            checkActive()
                            val c = inp.read(buf)
                            if (c < 0) break
                            out.write(buf, 0, c)
                            written += c
                            if (written > MAX_UPDATE_APK) throw MicUpdateException()
                            val pct = ((written * 100) / info.size).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                updateState(UpdateStage.DOWNLOADING, pct)
                            }
                        }
                    }
                }
                return
            } finally {
                currentCall = null
                resp.close()
            }
        }
    }

    private fun verifyApk(file: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = packageManager.getPackageArchiveInfo(file.absolutePath, flags) ?: throw MicUpdateException()
        if (archive.packageName != packageName) throw MicUpdateException()
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else @Suppress("DEPRECATION") archive.versionCode.toLong()
        if (archiveCode != info.versionCode || archiveCode <= BuildConfig.VERSION_CODE.toLong()) throw MicUpdateException()
        if (archive.versionName != info.versionName) throw MicUpdateException()
        val verifier = ApkVerifier.Builder(file).setMinCheckedPlatformVersion(26).setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT).build().verify()
        if (!verifier.isVerified) throw MicUpdateException()
        val signer = verifier.signerCertificates.singleOrNull()?.encoded ?: throw MicUpdateException()
        val digest = MessageDigest.getInstance("SHA-256").digest(signer).joinToString("") { "%02x".format(it) }
        if (!digest.equals(info.certificateSha256, true) || !digest.equals(UPDATE_CERT_SHA256, true)) throw MicUpdateException()
        val installed = if (Build.VERSION.SDK_INT >= 28) {
            packageManager.getPackageInfo(packageName, flags).signingInfo?.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        } else {
            @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, flags).signatures?.map { it.toByteArray() }.orEmpty()
        }
        if (installed.size != 1 || !installed[0].contentEquals(signer)) throw MicUpdateException()
    }

    private fun install(file: File) {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
        }
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0L, file.length()).use { out ->
                    file.inputStream().use { inp -> inp.copyTo(out, 65_536) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val si = Intent(this, UpdateInstallReceiver::class.java)
                    .setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(UpdateInstallReceiver.EXTRA_VERSION, info.versionName)
                session.commit(PendingIntent.getBroadcast(this, sessionId, si, flags).intentSender)
                committed = true
            }
            Updates.publish(UpdateState.Installing(info))
            file.delete()
        } catch (e: Throwable) {
            if (!committed) runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    private fun updateState(stage: UpdateStage, percent: Int) {
        if (cancelled.get()) return
        Updates.publish(UpdateState.Downloading(info, stage, percent.coerceIn(-1, 100)))
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(stage, percent)) }
    }

    private fun buildNotification(stage: UpdateStage, percent: Int): Notification {
        val title = when (stage) {
            UpdateStage.PREPARING, UpdateStage.DOWNLOADING -> getString(R.string.notif_update_downloading, info.versionName)
            UpdateStage.VERIFYING -> getString(R.string.notif_update_verify)
            UpdateStage.WAITING -> getString(R.string.notif_update_permission)
        }
        val detail = if (percent >= 0) getString(R.string.notif_update_percent, percent) else null
        val cancel = PendingIntent.getService(
            this, 31, Intent(this, UpdateDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            this, 32, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NotificationChannels.UPDATES)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .addAction(R.drawable.ic_stat_cancel, getString(R.string.cancel), cancel)
            .build()
    }

    private fun checkActive() {
        if (cancelled.get()) throw CancellationException()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(65_536)
            while (true) {
                val c = inp.read(buf)
                if (c < 0) break
                md.update(buf, 0, c)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val ACTION_START = "com.microphone.app.action.START_UPDATE"
        const val ACTION_CANCEL = "com.microphone.app.action.CANCEL_UPDATE"
        const val EXTRA_INFO = "update_info"
        const val NOTIFICATION_ID = 51

        @Volatile
        private var active: UpdateDownloadService? = null

        fun cancelActive() {
            active?.cancelDownload()
        }
    }
}
