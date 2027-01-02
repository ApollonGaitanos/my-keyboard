package com.kb.app

/**
 * Τι δείχνει η μπάρα. Τρεις σταθερές θέσεις: αριστερά ό,τι πατήθηκε, στη μέση η διόρθωση, δεξιά μία εναλλακτική.
 * Στη μέση και αριστερά το κείμενο ακολουθεί κάθε γράμμα. Η εναλλακτική και οι προβλέψεις
 * αλλάζουν μόνο όταν σταματήσει για λίγο το γράψιμο: έτσι η μπάρα δεν τρεμοπαίζει.
 * Μετά από σύρσιμο: στη μέση η λέξη που γράφτηκε, δεξιά και αριστερά οι επόμενες πιο πιθανές.
 */
class Strip {
    class Slot {
        var chip: Chip? = null
        /** Ό,τι έδειχνε πριν, όσο σβήνει. */
        var old: Chip? = null
        var at = 0L

        fun set(c: Chip?, now: Long, fade: Boolean) {
            if (c?.label != chip?.label || (c?.kind == 'r') != (chip?.kind == 'r')) {
                old = if (fade) chip else null
                at = if (fade) now else 0
            }
            chip = c
        }
    }

    val slots = List(3) { Slot() }
    private var last = emptyList<Chip>()

    /** Σε πόσα ms παύσης πρέπει να κληθεί το [settle]· 0 αν δεν εκκρεμεί τίποτα. */
    var wait = 0L
        private set

    fun update(list: List<Chip>, now: Long) {
        last = list
        val best = list.find { it.kind == 'b' }
        if (list.any { it.kind == 's' }) {
            for ((i, n) in intArrayOf(2, 0, 1).withIndex()) slots[i].set(list.getOrNull(n), now, true)
            wait = 0
        } else if (best != null) {
            slots[0].set(list.find { it.kind == 'r' } ?: Chip('r', best.label, best.full, best.plain), now, false)
            slots[1].set(best, now, false)
            wait = 420
        } else if (list.isEmpty()) {
            for (s in slots) s.set(null, now, true)
            wait = 0
        } else {
            // Ανάμεσα σε λέξεις: οι προβλέψεις μπαίνουν όταν δεν ακολουθήσει αμέσως άλλο γράμμα.
            wait = 300
        }
    }

    /** Το γράψιμο σταμάτησε για λίγο. */
    fun settle(now: Long) {
        if (wait == 0L) return
        wait = 0
        if (last.any { it.kind == 'b' }) {
            val alt = last.filter { it.kind == 'a' && it.label != slots[0].chip?.label }
            // Προτιμάμε μία λέξη από φράση που αλλάζει και τα προηγούμενα.
            slots[2].set(alt.find { it.label == slots[2].chip?.label } ?: alt.find { ' ' !in it.label } ?: alt.firstOrNull(), now, true)
        } else {
            val n = last.filter { it.kind == 'n' }
            slots[0].set(last.find { it.kind == 'r' } ?: n.getOrNull(2), now, true)
            slots[1].set(n.getOrNull(0), now, true)
            slots[2].set(n.getOrNull(1), now, true)
        }
    }

    /** Αυτό που πατήθηκε, όπως ισχύει τώρα· null αν η θέση δείχνει κάτι που δεν ισχύει πια. */
    fun at(i: Int): Chip? {
        val c = slots[i].chip ?: return null
        val composing = last.any { it.kind == 'b' }
        return if (wait == 0L || (composing && i < 2)) c else last.find { it.label == c.label && it.kind == c.kind }
    }
}
