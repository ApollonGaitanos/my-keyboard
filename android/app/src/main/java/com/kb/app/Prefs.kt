package com.kb.app

import android.content.Context

/** Όλες οι ρυθμίσεις, με τις προεπιλογές τους. Η οθόνη ρυθμίσεων χτίζεται από αυτές τις λίστες. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kb", Context.MODE_PRIVATE)

    class Toggle(val key: String, val title: String, val about: String, val default: Boolean)
    /** Το [short] είναι ό,τι χωρά πάνω στο κουμπί κάθε επιλογής. */
    class Choice(val key: String, val title: String, val options: List<String>, val short: List<String>, val default: Int)
    /** Αριθμός. Το [old] μεταφράζει την επιλογή που είχε ο χρήστης πριν την 0.6. */
    class Range(val key: String, val title: String, val about: String, val min: Int, val max: Int, val step: Int, val default: Int, val old: Pair<String, List<Int>>? = null, val show: (Int) -> String)
    class Tint(val key: String, val title: String)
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

    /** null = το χρώμα του θέματος. */
    fun get(t: Tint): Int? = if (sp.contains(t.key)) sp.getInt(t.key, 0) or OPAQUE else null
    fun set(t: Tint, c: Int?) = sp.edit().apply { if (c == null) remove(t.key) else putInt(t.key, c or OPAQUE) }.apply()

    /** Χρώματα από το wallpaper του κινητού. */
    var wallpaper: Boolean
        get() = sp.getBoolean("wallpaper", false)
        set(v) = sp.edit().putBoolean("wallpaper", v).apply()

    var greek: Boolean
        get() = sp.getBoolean("greek", true)
        set(v) = sp.edit().putBoolean("greek", v).apply()

    /** Τα πιο πρόσφατα πρώτα. */
    var emoji: List<String>
        get() = (sp.getString("recent", null) ?: "😂 ❤️ 🤣 😍 😊 🙏 😘 😭 👍 😅 😁 🔥 🥰 💕 🎉 😎 🤔 🙄").split(' ')
        set(v) = sp.edit().putString("recent", v.joinToString(" ")).apply()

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
        private const val OPAQUE = 0xFF shl 24
        private fun percent(off: String) = { v: Int -> if (v == 0) off else "$v%" }

        val THEME = Choice("theme", "Θέμα", listOf("Όπως το κινητό", "Φωτεινό", "Σκούρο"), listOf("Αυτόματο", "Φωτεινό", "Σκούρο"), 0)
        val OPEN = Choice("open", "Πόσες λέξεις μπορεί να αλλάξει", listOf("Μόνο την τελευταία", "Τις 2 τελευταίες", "Τις 3 τελευταίες", "Τις 5 τελευταίες"), listOf("1", "2", "3", "5"), 1)
        val PASTE = Choice("paste", "Κουμπί επικόλλησης", listOf("Χωρίς κουμπί", "Αριστερά στην μπάρα", "Δεξιά στην μπάρα"), listOf("Χωρίς", "Αριστερά", "Δεξιά"), 2)

        /** Ύψος πλήκτρων σε % του κανονικού. Αλλάζει σέρνοντας το πληκτρολόγιο. */
        val SIZE = Range("size", "Ύψος", "", 60, 170, 1, 100, "height" to listOf(80, 90, 100, 110, 120)) { "$it%" }
        val HOLD = Range("holdMs", "Χρόνος για κράτημα", "Πόσο κρατάς ένα πλήκτρο για τόνο ή σύμβολο", 100, 800, 10, 300, "hold" to listOf(220, 300, 420)) { "$it ms" }
        val HAPTIC = Range("buzz", "Δόνηση", "", 0, 100, 5, 60, "haptic" to listOf(0, 30, 60), percent("Κλειστή"))
        val SOUND = Range("sound", "Ήχος", "Στο αθόρυβο δεν ακούγεται", 0, 100, 5, 40, null, percent("Κλειστός"))

        val BACK = Tint("backColor", "Φόντο")
        val KEYS = Tint("keyColor", "Πλήκτρα")
        val HIT = Tint("hitColor", "Τονισμός")

        val RESIZE = Open("Ύψος πληκτρολογίου", "Σύρε το πάνω ή κάτω όσο θέλεις")

        val SPACE = Toggle("autospace", "Κενό μετά τα σημεία στίξης", "Βάζει μόνο του κενό μετά από . , ! ? : ;", true)
        val DOT = Toggle("dot", "Διπλό κενό για τελεία", "", true)
        val CAPS = Toggle("caps", "Αυτόματα κεφαλαία", "Στην αρχή κάθε πρότασης", true)
        val UNDO = Toggle("undo", "Η διαγραφή αναιρεί τη διόρθωση", "Κλειστό: σβήνει απλώς τον τελευταίο χαρακτήρα που βλέπεις", false)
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
            Section("Γράψιμο", "Διόρθωση, στίξη και επικόλληση", R.drawable.ic_spellcheck, listOf(
                "Διόρθωση" to listOf(OPEN, UNDO, LEARN),
                "Στίξη και κεφαλαία" to listOf(SPACE, DOT, CAPS),
                "Επικόλληση" to listOf(CLIP, PASTE),
            )),
            Section("Εμφάνιση", "Ύψος, θέμα, πλήκτρα και κινήσεις", R.drawable.ic_tune, listOf(
                "Μέγεθος" to listOf(RESIZE, NUMBERS, EMOJI),
                "Πλήκτρα" to listOf(THEME, BORDERS, HINTS, BUBBLE),
                "Κινήσεις" to listOf(ANIMATE, TEXT),
            )),
            Section("Αφή και ήχος", "Δόνηση, ήχος και χρόνος για κράτημα", R.drawable.ic_vibration, listOf(
                "Όταν πατάς ένα πλήκτρο" to listOf(HAPTIC, SOUND),
                "Όταν το κρατάς" to listOf(HOLD),
            )),
        )
        val OPEN_WORDS = listOf(1, 2, 3, 5)
    }
}
