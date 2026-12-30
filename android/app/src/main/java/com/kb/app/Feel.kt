package com.kb.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Δόνηση και ήχος των πλήκτρων. Πηγαίνουν απευθείας στη συσκευή και όχι από το performHapticFeedback και τους
 * ήχους αφής: αυτά σωπαίνουν όταν ο χρήστης έχει κλείσει την απόκριση αφής για όλο το κινητό.
 */
class Feel(ctx: Context) {
    enum class Tap(val sound: Int) {
        KEY(AudioManager.FX_KEYPRESS_STANDARD), SPACE(AudioManager.FX_KEYPRESS_SPACEBAR),
        DELETE(AudioManager.FX_KEYPRESS_DELETE), ENTER(AudioManager.FX_KEYPRESS_RETURN)
    }

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator else ctx.getSystemService(Vibrator::class.java)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private var light: VibrationEffect? = null
    private var strong: VibrationEffect? = null
    private var volume = 0f
    private var strength = -1

    fun apply(p: Prefs) {
        val s = p.get(Prefs.HAPTIC)
        if (s != strength) {
            strength = s
            light = effect(s / 100f, 12)
            strong = effect((s / 100f * 1.5f).coerceAtMost(1f), 22)
        }
        val v = p.get(Prefs.SOUND) / 100f
        if (v > 0 && volume == 0f) audio?.loadSoundEffects()
        // Το αυτί ακούει λογαριθμικά: έτσι και τα χαμηλά του ρυθμιστή διαφέρουν μεταξύ τους.
        volume = v * v
    }

    private fun effect(scale: Float, ms: Long): VibrationEffect? {
        val v = vibrator
        if (scale <= 0 || v == null || !v.hasVibrator()) return null
        return when {
            Build.VERSION.SDK_INT >= 30 && v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) ->
                VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, scale).compose()
            v.hasAmplitudeControl() -> VibrationEffect.createOneShot(ms, (scale * 255).toInt().coerceIn(1, 255))
            // Χωρίς έλεγχο έντασης, η διάρκεια κάνει τη διαφορά.
            else -> VibrationEffect.createOneShot((ms * (.5f + 1.5f * scale)).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)
        }
    }

    @SuppressLint("MissingPermission")
    private fun shake(e: VibrationEffect?) {
        val v = vibrator ?: return
        if (e == null) return
        // «Μιμείται φυσικό πλήκτρο»: δεν εξαρτάται από την απόκριση αφής του κινητού και ισχύει και στην εξοικονόμηση μπαταρίας.
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_PHYSICAL_EMULATION))
        else @Suppress("DEPRECATION") v.vibrate(e, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
    }

    /** Στο αθόρυβο το Android δεν παίζει τον ήχο. */
    fun tap(t: Tap = Tap.KEY) {
        shake(light)
        sound(t)
    }

    fun sound(t: Tap = Tap.KEY) { if (volume > 0) audio?.playSoundEffect(t.sound, volume) }

    /** Μόνο δόνηση, π.χ. σε κάθε λέξη που μαρκάρει το σύρσιμο. */
    fun step() = shake(light)

    fun hold() = shake(strong)
}
