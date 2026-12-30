# Αυτόματες ενημερώσεις: εκκρεμεί

Δεν χτίζονται ακόμα και δεν έχουν δοκιμαστεί σε συσκευή. Χρειάζονται μια διεύθυνση με `version.json`
(`code`, `name`, `sha256`, `file`) και το APK. Το `Updater.kt.txt` μπαίνει δίπλα στα υπόλοιπα, και αυτά στη θέση τους:

## MainActivity.onCreate, πριν το «Το λεξικό μου»
```
        if (Updater.on) {
            header("Ενημερώσεις")
            toggle(Prefs.UPDATE)
            lateinit var sub: TextView
            sub = row("Έλεγχος τώρα", "Έκδοση ${packageManager.getPackageInfo(packageName, 0).versionName}") { update(sub) }
        }
```

## MainActivity
```
    private fun update(sub: TextView) {
        // Μία φορά: το Android ζητά άδεια για να εγκαθιστά το πληκτρολόγιο τις δικές του εκδόσεις.
        if (!packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
            sub.text = "Δώσε την άδεια και πάτησέ το ξανά"
            return
        }
        sub.text = "Ψάχνω…"
        Updater.screen = { ask, error -> if (ask != null) startActivity(ask) else sub.text = "Δεν εγκαταστάθηκε. $error" }
        thread {
            val r = Updater.check(applicationContext)
            runOnUiThread {
                sub.text = when (r) {
                    is Updater.Result.Latest -> "Έχεις την τελευταία έκδοση"
                    is Updater.Result.Installing -> "Εγκαθίσταται η ${r.name}. Η οθόνη θα κλείσει μόνη της."
                    is Updater.Result.Failed -> r.why
                }
            }
        }
    }

    override fun onDestroy() {
        Updater.screen = null
        super.onDestroy()
    }
```

## Prefs
```
    /** Μια ενημέρωση κατέβηκε, αλλά το Android θέλει επιβεβαίωση. */
    var updateWaits: Boolean
        get() = sp.getBoolean("updateWaits", false)
        set(v) = sp.edit().putBoolean("updateWaits", v).apply()

        val UPDATE = Toggle("update", "Αυτόματες ενημερώσεις", "Τη νύχτα, με Wi-Fi", true)
```

## KeyboardService.onStartInputView (και Updater.schedule(this) στο onCreate)
```
        if (prefs.updateWaits) {
            prefs.updateWaits = false
            view.flash("Νέα έκδοση: άνοιξε το «Πληκτρολόγιο»")
        }
```

## AndroidManifest
```
    <!-- Μόνο για τις ενημερώσεις (Updater.kt). Κανένα άλλο αρχείο δεν ανοίγει σύνδεση. -->
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
    <uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
        <service android:name=".UpdateJob" android:permission="android.permission.BIND_JOB_SERVICE" />
        <receiver android:name=".InstallResult" android:exported="false" />
        <receiver android:name=".Updated" android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
```

## app/build.gradle.kts, defaultConfig (και buildFeatures { buildConfig = true })
```
        val updates = findProperty("updates") as String? ?: ""
        buildConfigField("String", "UPDATES", "\"$updates\"")
        manifestPlaceholders["cleartext"] = updates.startsWith("http://").toString()
```
