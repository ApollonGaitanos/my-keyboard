package com.kb.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** Η μηχανή διόρθωσης σε Rust. */
object Engine {
    const val TYPED = 1f
    const val PICKED = 1.5f
    const val ADDED = 6f

    @Volatile private var loading = false
    var ready = false
        private set
    private val waiting = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var userFile: File
    private var written = 0

    /** Φορτώνει στο παρασκήνιο· το [done] τρέχει στο κύριο νήμα. */
    fun start(ctx: Context, done: () -> Unit) {
        if (ready) return done()
        if (Prefs.locked(ctx)) return
        waiting += done
        if (loading) return
        loading = true
        val app = ctx.applicationContext
        userFile = File(app.filesDir, "user.txt")
        thread {
            System.loadLibrary("kbengine")
            val stamp = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val model = File(app.filesDir, "model-$stamp")
            if (!model.exists()) {
                app.filesDir.listFiles { f -> f.name.startsWith("model-") }?.forEach { it.delete() }
                val tmp = File(app.filesDir, "tmp")
                GZIPInputStream(app.assets.open("model.bin"), 1 shl 16).use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
                tmp.renameTo(model)
            }
            val ok = load(model.path, if (userFile.exists()) userFile.readText() else "")
            main.post {
                loading = false
                if (ok) {
                    loadUser()
                    ready = true
                    waiting.forEach { it() }
                }
                waiting.clear()
            }
        }
    }

    /** Γράφει πρώτα σε προσωρινό αρχείο, ώστε να μη χαθεί το λεξικό αν διακοπεί. */
    fun persist() {
        if (!ready) return
        val s = saveUser()
        // Το πληκτρολόγιο κλείνει συχνά χωρίς να έμαθε κάτι: τότε δεν ξαναγράφεται το αρχείο.
        if (s.hashCode() == written) return
        written = s.hashCode()
        thread {
            synchronized(this) {
                val tmp = File(userFile.path + ".tmp")
                tmp.writeText(s)
                tmp.renameTo(userFile)
            }
        }
    }

    fun learned(): List<String> =
        if (!ready) emptyList()
        else saveUser().lineSequence().map { it.split(' ') }.filter { it.size >= 3 && (it[0] == "w" || it[0] == "f") && it[2].toFloat() >= 3f }.map { it[1] }.sorted().toList()

    @JvmStatic private external fun load(path: String, user: String): Boolean
    @JvmStatic private external fun loadUser()
    @JvmStatic private external fun saveUser(): String
    @JvmStatic external fun greek(on: Boolean)
    @JvmStatic external fun begin(before: String)
    /**
     * Μετά το [begin]: τα γράμματα της λέξης που ακολουθεί, ως το πρώτο κενό, μένουν όπως γράφονται. Στην οθόνη έμεινε το [seen],
     * από τα πλήκτρα που είχαν πατηθεί το [raw], και το [refused] έσβησε μαζί με τον τόνο του.
     */
    @JvmStatic external fun keep(seen: String, raw: String, refused: String)
    /** Το [capital] λέει ότι ο χρήστης άρχισε εδώ λέξη με κεφαλαίο επίτηδες: μάλλον γράφει όνομα. */
    @JvmStatic external fun touch(x: Float, y: Float, capital: Boolean)
    /**
     * Γράψιμο με σύρσιμο: οι πιο πιθανές λέξεις για το ίχνος (x, y, x, y…), μετά από όσα είχε δώσει το [begin]. Μία σε κάθε γραμμή.
     * Το [from] και το [to] λένε αν η λέξη αρχίζει και τελειώνει σε πέρασμα από το κενό ή από στίξη, χωρίς να σηκωθεί το δάχτυλο.
     */
    @JvmStatic external fun slide(path: FloatArray, from: Boolean, to: Boolean): String
    /** Αν το δάχτυλο μόλις που άγγιξε το κενό και το ίχνος είναι μάλλον δύο λέξεις: το σημείο που τις χωρίζει, αλλιώς -1. */
    @JvmStatic external fun cut(path: FloatArray, from: Boolean, to: Boolean): Int
    @JvmStatic external fun accent(c: String)
    @JvmStatic external fun backspace()
    @JvmStatic external fun freeze(n: Int)
    /** Αν το τελευταίο κενό μπορεί να ήταν γράμμα που ξέφυγε, οπότε η λέξη πριν από αυτό ίσως συνεχίζεται. */
    @JvmStatic external fun doubtful(): Boolean
    @JvmStatic external fun state(): String
    @JvmStatic external fun learn(before: String, text: String, weight: Float)
    @JvmStatic external fun forget(word: String)
}
