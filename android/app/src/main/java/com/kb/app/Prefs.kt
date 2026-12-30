package com.kb.app

import android.content.Context

/** Όλες οι ρυθμίσεις, με τις προεπιλογές τους. Η οθόνη ρυθμίσεων χτίζεται από αυτές τις λίστες. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kb", Context.MODE_PRIVATE)

    class Toggle(val key: String, val title: String, val about: String, val default: Boolean)
    class Choice(val key: String, val title: String, val options: List<String>, val default: Int)

    fun get(t: Toggle) = sp.getBoolean(t.key, t.default)
    fun set(t: Toggle, on: Boolean) = sp.edit().putBoolean(t.key, on).apply()
    fun get(c: Choice) = sp.getInt(c.key, c.default).coerceIn(c.options.indices)
    fun set(c: Choice, i: Int) = sp.edit().putInt(c.key, i).apply()

    var greek: Boolean
        get() = sp.getBoolean("greek", true)
        set(v) = sp.edit().putBoolean("greek", v).apply()

    /** Τα πιο πρόσφατα πρώτα. */
    var emoji: List<String>
        get() = (sp.getString("recent", null) ?: "😂 ❤️ 🤣 😍 😊 🙏 😘 😭 👍 😅 😁 🔥 🥰 💕 🎉 😎 🤔 🙄").split(' ')
        set(v) = sp.edit().putString("recent", v.joinToString(" ")).apply()

    /** Βρέθηκε νέα έκδοση, αλλά το Android θέλει επιβεβαίωση. */
    var updateWaits: Boolean
        get() = sp.getBoolean("updateWaits", false)
        set(v) = sp.edit().putBoolean("updateWaits", v).apply()

    /** Το είπε ήδη η μπάρα. */
    var updateTold: Boolean
        get() = sp.getBoolean("updateTold", false)
        set(v) = sp.edit().putBoolean("updateTold", v).apply()

    companion object {
        val THEME = Choice("theme", "Θέμα", listOf("Όπως το κινητό", "Φωτεινό", "Σκούρο"), 0)
        val HEIGHT = Choice("height", "Ύψος πλήκτρων", listOf("Πολύ χαμηλό", "Χαμηλό", "Κανονικό", "Ψηλό", "Πολύ ψηλό"), 2)
        val HAPTIC = Choice("haptic", "Δόνηση", listOf("Καμία", "Ελαφριά", "Κανονική"), 2)
        val HOLD = Choice("hold", "Χρόνος για κράτημα", listOf("Σύντομος", "Κανονικός", "Μεγάλος"), 1)
        val OPEN = Choice("open", "Πόσες λέξεις μπορεί να αλλάξει", listOf("Μόνο την τελευταία", "Τις 2 τελευταίες", "Τις 3 τελευταίες", "Τις 5 τελευταίες"), 1)

        val SPACE = Toggle("autospace", "Κενό μετά τα σημεία στίξης", "Βάζει μόνο του κενό μετά από . , ! ? : ;", true)
        val DOT = Toggle("dot", "Διπλό κενό για τελεία", "", true)
        val CAPS = Toggle("caps", "Αυτόματα κεφαλαία", "Στην αρχή κάθε πρότασης", true)
        val UNDO = Toggle("undo", "Η διαγραφή αναιρεί τη διόρθωση", "Κλειστό: σβήνει απλώς τον τελευταίο χαρακτήρα που βλέπεις", false)
        val LEARN = Toggle("learn", "Μαθαίνει από όσα γράφω", "Μένουν μόνο στο κινητό σου", true)
        val NUMBERS = Toggle("numbers", "Σειρά αριθμών", "Μόνιμα πάνω από τα γράμματα", false)
        val HINTS = Toggle("hints", "Σύμβολα στη γωνία των πλήκτρων", "", true)
        val BUBBLE = Toggle("bubble", "Μεγέθυνση γράμματος", "Το γράμμα εμφανίζεται πάνω από το δάχτυλο", true)
        val ANIMATE = Toggle("animate", "Κινήσεις", "Στα πλήκτρα, στην μπάρα και στη διόρθωση", true)

        val TEXT = Toggle("text", "Κίνηση μέσα στο κείμενο", "Το γράμμα και ο κέρσορας γλιστρούν στη θέση τους, σε όσες εφαρμογές το επιτρέπουν", true)
        val EMOJI = Toggle("emoji", "Πλήκτρο emoji", "Τα emoji ανοίγουν πάντα και με κράτημα στο enter", true)

        val UPDATE = Toggle("update", "Αυτόματες ενημερώσεις", "Μία φορά τη μέρα, με Wi-Fi, όταν δεν χρησιμοποιείς το κινητό", true)

        val SECTIONS = listOf(
            "Γράψιμο" to listOf(OPEN, UNDO, SPACE, DOT, CAPS, LEARN),
            "Εμφάνιση" to listOf(THEME, HEIGHT, NUMBERS, EMOJI, HINTS, BUBBLE, ANIMATE, TEXT),
            "Αφή" to listOf(HAPTIC, HOLD),
        )
        val OPEN_WORDS = listOf(1, 2, 3, 5)
    }
}
