package com.kb.app

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Αυτόματες ενημερώσεις. Το μοναδικό σημείο της εφαρμογής που αγγίζει το δίκτυο: διαβάζει δύο αρχεία
 * από μια σταθερή διεύθυνση (τις εκδόσεις του repo) και δεν στέλνει τίποτα. Το Android δέχεται μόνο APK με το ίδιο κλειδί υπογραφής.
 */
object Updater {
    val source: String = BuildConfig.UPDATES
    val on get() = source.isNotEmpty()
    private const val JOB = 1

    /** Μία φορά τη μέρα, με Wi-Fi και το κινητό αδρανές: η εγκατάσταση κλείνει για λίγο το πληκτρολόγιο. */
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (!on || !Prefs(ctx).get(Prefs.UPDATE)) return js.cancel(JOB)
        if (js.getPendingJob(JOB) != null) return
        js.schedule(
            JobInfo.Builder(JOB, ComponentName(ctx, UpdateJob::class.java))
                .setPeriodic(24 * 3600_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresDeviceIdle(true)
                .build()
        )
    }

    sealed class Result {
        object Latest : Result()
        class Installing(val name: String) : Result()
        /** Υπάρχει νέα έκδοση, αλλά το Android δεν έχει δώσει ακόμα άδεια εγκατάστασης. */
        class Waiting(val name: String) : Result()
        class Failed(val why: String) : Result()
    }

    private fun open(path: String) = (URL(URL(source), path).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        useCaches = false
        if (responseCode != 200) throw java.io.IOException("HTTP $responseCode")
    }

    /** Τρέχει σε δικό του νήμα, όχι στο κύριο. */
    @Synchronized
    fun check(ctx: Context): Result = try {
        val v = JSONObject(open("version.json").inputStream.use { it.readBytes().decodeToString() })
        val name = v.getString("name")
        val now = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
        val apk = File(ctx.cacheDir, "update.apk")
        if (v.getLong("code") <= now) {
            apk.delete()
            Prefs(ctx).updateWaits = false
            Result.Latest
        } else if (!ctx.packageManager.canRequestPackageInstalls()) {
            waits(ctx)
            Result.Waiting(name)
        } else {
            val want = v.getString("sha256")
            if (!apk.exists() || hash(apk) != want) {
                open(v.getString("file")).inputStream.use { i -> apk.outputStream().use { i.copyTo(it, 1 shl 16) } }
            }
            if (hash(apk) != want) {
                apk.delete()
                Result.Failed("Το αρχείο δεν κατέβηκε σωστά")
            } else {
                install(ctx, apk)
                Result.Installing(name)
            }
        }
    } catch (e: java.io.IOException) {
        Result.Failed("Δεν υπάρχει σύνδεση με τις ενημερώσεις")
    } catch (e: Exception) {
        Result.Failed(e.message ?: e.javaClass.simpleName)
    }

    /** Χρειάζεται ένα πάτημα από τον χρήστη: το λέει η μπάρα, μία φορά για κάθε έκδοση που βρέθηκε. */
    fun waits(ctx: Context) {
        Prefs(ctx).updateWaits = true
        Prefs(ctx).updateTold = false
    }

    private fun hash(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val b = ByteArray(1 shl 16)
            while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(ctx.packageName)
        p.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            s.openWrite("app", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o, 1 shl 16) }; s.fsync(o) }
            // Το σύστημα συμπληρώνει το αποτέλεσμα στο Intent, γι' αυτό πρέπει να είναι μεταβλητό.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResult::class.java), flags).intentSender)
        }
    }

    /** Η οθόνη ρυθμίσεων είναι ανοιχτή, άρα μπορεί να εμφανιστεί το παράθυρο επιβεβαίωσης του Android. */
    var screen: ((Intent?, String?) -> Unit)? = null
}

class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        thread { Updater.check(this); jobFinished(p, false) }
        return true
    }

    /** Χάθηκε το Wi-Fi ή πιάστηκε το κινητό: ξανά αργότερα. */
    override fun onStopJob(p: JobParameters) = true
}

class InstallResult : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                // Στο παρασκήνιο δεν ανοίγει παράθυρο: το λέει η μπάρα του πληκτρολογίου την επόμενη φορά.
                Updater.screen?.invoke(ask, null) ?: Updater.waits(ctx)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Updater.screen?.invoke(null, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "")
        }
    }
}

/** Αμέσως μετά την ενημέρωση ξεδιπλώνει το λεξικό, ώστε το πρώτο άνοιγμα να μην περιμένει. */
class Updated : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Prefs(ctx).updateWaits = false
        val wait = goAsync()
        Engine.start(ctx) { wait.finish() }
    }
}
