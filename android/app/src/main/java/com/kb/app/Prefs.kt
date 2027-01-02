package com.kb.app

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import org.json.JSONArray

/** Όλες οι ρυθμίσεις, με τις προεπιλογές τους. Η οθόνη ρυθμίσεων χτίζεται από αυτές τις λίστες. */
class Prefs(private val ctx: Context) {
    /**
     * Μετά από επανεκκίνηση και πριν το πρώτο ξεκλείδωμα, το Android κρατά κλειδωμένα τα αρχεία της εφαρμογής.
     * Τότε διαβάζεται το αντίγραφο του [keepCopy], που είναι σε χώρο ανοιχτό από την αρχή.
     */
    val locked = locked(ctx)
    private val early: SharedPreferences by lazy { ctx.createDeviceProtectedStorageContext().getSharedPreferences("early", Context.MODE_PRIVATE) }
    private val sp = if (locked) early else ctx.getSharedPreferences("kb", Context.MODE_PRIVATE)

    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == null || key in EARLY) copy() }

    /** Κρατά το αντίγραφο ενημερωμένο όσο ζει αυτό το αντικείμενο. */
    fun keepCopy() {
        if (locked) return
        copy()
        sp.registerOnSharedPreferenceChangeListener(changed)
    }

    /** Μόνο πώς φαίνεται και πώς νιώθει το πληκτρολόγιο. Τίποτα από όσα γράφει ο χρήστης. */
    private fun copy() = early.edit().clear().apply {
        for ((k, v) in sp.all) if (k in EARLY) when (v) {
            is Int -> putInt(k, v)
            is Boolean -> putBoolean(k, v)
            is String -> putString(k, v)
        }
    }.apply()

    /** Πόσες φορές έπεσε το πληκτρολόγιο πριν ξεκλειδώσει το κινητό. Μηδενίζεται με το ξεκλείδωμα. */
    var crashes: Int
        get() = early.getInt("crashes", 0)
        @android.annotation.SuppressLint("ApplySharedPref")
        set(v) { early.edit().putInt("crashes", v).commit() }

    class Toggle(val key: String, val title: String, val about: String, val default: Boolean)
    /** Το [short] είναι ό,τι χωρά πάνω στο κουμπί κάθε επιλογής. */
    class Choice(val key: String, val title: String, val options: List<String>, val short: List<String>, val default: Int)
    /** Αριθμός. Το [old] μεταφράζει την επιλογή που είχε ο χρήστης πριν την 0.6. */
    class Range(val key: String, val title: String, val about: String, val min: Int, val max: Int, val step: Int, val default: Int, val old: Pair<String, List<Int>>? = null, val show: (Int) -> String)
    /** Μια γραμμή που ανοίγει κάτι δικό της. */
    class Open(val title: String, val about: String)
    /** Μία κατηγορία στην αρχική, με τις ομάδες της. */
    class Section(val title: String, val about: String, val icon: Int, val groups: List<Pair<String, List<Any>>>)

    fun get(t: Toggle) = sp.getBoolean(t.key, t.default)
    fun set(t: Toggle, on: Boolean) = sp.edit().putBoolean(t.key, on).apply()
    fun get(c: Choice) = sp.getInt(c.key, c.default).coerceIn(c.options.indices)
    fun set(c: Choice, i: Int) = sp.edit().putInt(c.key, i).apply()

    fun get(r: Range): Int {
        val before = r.old?.let { (key, values) -> if (sp.contains(key)) values.getOrNull(sp.getInt(key, -1)) else null }
        return sp.getInt(r.key, before ?: r.default).coerceIn(r.min, r.max)
    }
    fun set(r: Range, v: Int) = sp.edit().putInt(r.key, v.coerceIn(r.min, r.max)).apply()

    /** Το θέμα που διάλεξε ο χρήστης: ένα από τα [Look.READY], ένα δικό του, ή [Look.BASIC] και [Look.PHONE]. */
    var look: String
        get() = sp.getString("look", null) ?: before()
        set(v) = sp.edit().putString("look", v).apply()

    /** Τα θέματα που έφτιαξε ο ίδιος. */
    var looks: List<Look>
        get() = JSONArray(sp.getString("looks", "[]")).let { a -> List(a.length()) { Look.of(a.getJSONObject(it)) } }
        set(v) = sp.edit().putString("looks", JSONArray(v.map { it.json() }).toString()).apply()

    /** Μία φορά: τα χρώματα που είχαν οριστεί πριν την 0.8 γίνονται θέμα, για να μη χαθούν. */
    private fun before(): String {
        fun tint(key: String) = if (sp.contains(key)) sp.getInt(key, 0) or OPAQUE else null
        val phone = sp.getBoolean("wallpaper", false)
        val l = Palette.before(ctx, tint("backColor"), tint("keyColor"), tint("hitColor"), phone)
        if (l != null && l !in Look.READY) looks = looks.filter { it.id != l.id } + l
        return (l?.id ?: if (phone) Look.PHONE else Look.BASIC).also { look = it }
    }

    var greek: Boolean
        get() = sp.getBoolean("greek", true)
        set(v) = sp.edit().putBoolean("greek", v).apply()

    /** Τα πιο πρόσφατα πρώτα. */
    var emoji: List<String>
        get() = (sp.getString("recent", null) ?: "😂 ❤️ 🤣 😍 😊 🙏 😘 😭 👍 😅 😁 🔥 🥰 💕 🎉 😎 🤔 🙄").split(' ')
        set(v) { if (!locked) sp.edit().putString("recent", v.joinToString(" ")).apply() }

    /** Πότε αντιγράφηκε το τελευταίο κείμενο που δεν χρειάζεται πια να προτείνει η μπάρα. */
    var clipSeen: Long
        get() = sp.getLong("clipSeen", 0)
        set(v) = sp.edit().putLong("clipSeen", v).apply()

    /** Βρέθηκε νέα έκδοση, αλλά το Android θέλει επιβεβαίωση. */
    var updateWaits: Boolean
        get() = sp.getBoolean("updateWaits", false)
        set(v) = sp.edit().putBoolean("updateWaits", v).apply()

    /** Το είπε ήδη η μπάρα. */
    var updateTold: Boolean
        get() = sp.getBoolean("updateTold", false)
        set(v) = sp.edit().putBoolean("updateTold", v).apply()

    companion object {
        fun locked(c: Context) = !c.getSystemService(UserManager::class.java).isUserUnlocked

        private const val OPAQUE = 0xFF shl 24
        private fun percent(off: String) = { v: Int -> if (v == 0) off else "$v%" }

        val THEME = Choice("theme", "Φωτεινό ή σκούρο", listOf("Όπως το κινητό", "Φωτεινό", "Σκούρο"), listOf("Αυτόματο", "Φωτεινό", "Σκούρο"), 0)
        val OPEN = Choice("open", "Πόσες λέξεις μπορεί να αλλάξει", listOf("Μόνο αυτή που γράφω", "Τις 2 τελευταίες", "Τις 3 τελευταίες", "Τις 5 τελευταίες"), listOf("1", "2", "3", "5"), 2)
        val PASTE = Choice("paste", "Κουμπί επικόλλησης", listOf("Χωρίς κουμπί", "Αριστερά στην μπάρα", "Δεξιά στην μπάρα"), listOf("Χωρίς", "Αριστερά", "Δεξιά"), 2)

        /** Ύψος πλήκτρων σε % του κανονικού. Αλλάζει σέρνοντας το πληκτρολόγιο. */
        val SIZE = Range("size", "Ύψος", "", 60, 170, 1, 100, "height" to listOf(80, 90, 100, 110, 120)) { "$it%" }
        val HOLD = Range("holdMs", "Χρόνος για κράτημα", "Πόσο κρατάς ένα πλήκτρο για τόνο ή σύμβολο", 100, 800, 10, 300, "hold" to listOf(220, 300, 420)) { "$it ms" }
        val HAPTIC = Range("buzz", "Δόνηση", "", 0, 100, 5, 60, "haptic" to listOf(0, 30, 60), percent("Κλειστή"))
        val SOUND = Range("sound", "Ήχος", "Στο αθόρυβο δεν ακούγεται", 0, 100, 5, 40, null, percent("Κλειστός"))

        val RESIZE = Open("Ύψος πληκτρολογίου", "Σύρε το πάνω ή κάτω όσο θέλεις")

        val SLIDE = Toggle("slide", "Γράψιμο με σύρσιμο", "Σύρε το δάχτυλο από γράμμα σε γράμμα. Η λέξη γράφεται όταν το σηκώσεις ή όταν περάσεις από το κενό ή από σημείο στίξης, και συνεχίζεις με την επόμενη", true)
        val SPACE = Toggle("autospace", "Κενό μετά τα σημεία στίξης", "Βάζει μόνο του κενό μετά από . , ! ? : ;", true)
        val DOT = Toggle("dot", "Διπλό κενό για τελεία", "", true)
        val CAPS = Toggle("caps", "Αυτόματα κεφαλαία", "Στην αρχή κάθε πρότασης", true)
        val UNDO = Toggle("undo", "Η διαγραφή αναιρεί τη διόρθωση", "Μετά το κενό ξαναφέρνει όσα πάτησες. Κλειστό: σβήνει απλώς τον τελευταίο χαρακτήρα που βλέπεις", false)
        val LEARN = Toggle("learn", "Μαθαίνει από όσα γράφω", "Μένουν μόνο στο κινητό σου", true)
        val CLIP = Toggle("clip", "Πρόταση για επικόλληση", "Ό,τι αντέγραψες εμφανίζεται στην μπάρα, μέχρι να γράψεις κάτι άλλο", true)
        val BORDERS = Toggle("borders", "Πλαίσια πλήκτρων", "Κλειστό: μόνο τα γράμματα πάνω στο φόντο", true)
        val NUMBERS = Toggle("numbers", "Σειρά αριθμών", "Μόνιμα πάνω από τα γράμματα", false)
        val HINTS = Toggle("hints", "Σύμβολα στη γωνία των πλήκτρων", "", true)
        val BUBBLE = Toggle("bubble", "Μεγέθυνση γράμματος", "Το γράμμα εμφανίζεται πάνω από το δάχτυλο", true)
        val ANIMATE = Toggle("animate", "Κινήσεις", "Στα πλήκτρα, στην μπάρα και στη διόρθωση", true)

        val TEXT = Toggle("text", "Κίνηση μέσα στο κείμενο", "Το γράμμα και ο κέρσορας γλιστρούν στη θέση τους, σε όσες εφαρμογές το επιτρέπουν", true)
        val EMOJI = Toggle("emoji", "Πλήκτρο emoji", "Τα emoji ανοίγουν πάντα και με κράτημα στο enter", true)

        val UPDATE = Toggle("update", "Αυτόματες ενημερώσεις", "Μία φορά τη μέρα, με Wi-Fi, όταν δεν χρησιμοποιείς το κινητό", true)

        val PAGES = listOf(
            Section("Γράψιμο", "Διόρθωση, σύρσιμο, στίξη και επικόλληση", R.drawable.ic_spellcheck, listOf(
                "Διόρθωση" to listOf(OPEN, UNDO, LEARN),
                "Σύρσιμο" to listOf(SLIDE),
                "Στίξη και κεφαλαία" to listOf(SPACE, DOT, CAPS),
                "Επικόλληση" to listOf(CLIP, PASTE),
            )),
            Section("Εμφάνιση", "Ύψος, πλήκτρα και κινήσεις", R.drawable.ic_tune, listOf(
                "Μέγεθος" to listOf(RESIZE, NUMBERS, EMOJI),
                "Πλήκτρα" to listOf(BORDERS, HINTS, BUBBLE),
                "Κινήσεις" to listOf(ANIMATE, TEXT),
            )),
            Section("Αφή και ήχος", "Δόνηση, ήχος και χρόνος για κράτημα", R.drawable.ic_vibration, listOf(
                "Όταν πατάς ένα πλήκτρο" to listOf(HAPTIC, SOUND),
                "Όταν το κρατάς" to listOf(HOLD),
            )),
        )
        /** Μαζί με τη λέξη που γράφεται. */
        val OPEN_WORDS = listOf(1, 2, 3, 5)

        private val EARLY = listOf(THEME, PASTE).map { it.key } + listOf(SIZE, HOLD, HAPTIC, SOUND).flatMap { listOfNotNull(it.key, it.old?.first) } +
            listOf(BORDERS, NUMBERS, HINTS, BUBBLE, ANIMATE, EMOJI).map { it.key } + listOf("look", "looks", "greek")
    }
}
