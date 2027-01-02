package com.example.gothere.settled

import android.content.Context
import com.example.gothere.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.posthog.PostHog
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Feature flag `settled_mode` (PostHog), off by default, with a debug override. */
object SettledFlag {
    const val KEY = "settled_mode"
    private const val PREFS = "settled_prefs"
    private const val KEY_DEBUG_OVERRIDE = "debug_flag_override"

    private const val KEY_LAST_KNOWN = "flag_last_known"

    /** Live value (PostHog keeps flags on disk between launches). Remembered for [isOnCached]. */
    fun isOn(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_OVERRIDE, false)) return true
        val on = runCatching { PostHog.isFeatureEnabled(KEY, false) }.getOrDefault(false)
        prefs.edit().putBoolean(KEY_LAST_KNOWN, on).apply()
        return on
    }

    /** Last value seen in the app, for the boot receiver where PostHog is not set up. */
    fun isOnCached(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return (BuildConfig.DEBUG && prefs.getBoolean(KEY_DEBUG_OVERRIDE, false)) || prefs.getBoolean(KEY_LAST_KNOWN, false)
    }

    fun setDebugOverride(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DEBUG_OVERRIDE, on).apply()
    }
}

/**
 * Settled data. Profile: local copy + Firestore users/{uid}/settled/profile (with
 * nextDeadlines and topics for Localista). Trips: on the device only, unless the
 * user turns on backup (off by default), then users/{uid}/settled/trips.
 */
object SettledStore {
    private const val PREFS = "settled_prefs"
    private const val KEY_PROFILE = "profile_v1"
    private const val KEY_TRIPS = "trips_v1"
    private const val KEY_BACKUP = "trips_backup_on"
    private const val KEY_READY = "renewal_ready_v1"
    private const val KEY_REVIEW_PREFIX = "review_v1_"
    private const val KEY_REVIEW_LOGGED_PREFIX = "review_logged_"
    private const val KEY_LETTERS = "letters_v1"

    @Volatile private var cachedRules: Pair<String, SettledRules>? = null

    /** Rules in the app language (Spanish text when the app runs in Spanish). Re-read if the language changes. */
    fun rules(context: Context): SettledRules {
        val lang = if (context.resources.configuration.locales[0].language == "es") "es" else "en"
        cachedRules?.let { (l, r) -> if (l == lang) return r }
        return SettledEngine.parse(
            context.assets.open("settled/es_rules.json").bufferedReader().use { it.readText() }, lang
        ).also { cachedRules = lang to it }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Profile

    fun profile(context: Context): SettledProfile? =
        prefs(context).getString(KEY_PROFILE, null)?.let { runCatching { decodeProfile(JSONObject(it)) }.getOrNull() }

    fun saveProfile(context: Context, p: SettledProfile) {
        prefs(context).edit().putString(KEY_PROFILE, encodeProfile(p).toString()).apply()
        syncProfile(context, p)
        SettledReminders.reschedule(context)
    }

    fun clear(context: Context) {
        SettledReminders.cancelAll(context)
        val prefs = prefs(context)
        val editor = prefs.edit().remove(KEY_PROFILE).remove(KEY_TRIPS).remove(KEY_BACKUP).remove(KEY_READY).remove(KEY_LETTERS)
        prefs.all.keys.filter { it.startsWith(KEY_REVIEW_PREFIX) || it.startsWith(KEY_REVIEW_LOGGED_PREFIX) }
            .forEach { editor.remove(it) }
        editor.apply()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val col = FirebaseFirestore.getInstance().collection("users").document(uid).collection("settled")
        col.document("profile").delete()
        col.document("trips").delete()
    }

    // Renewal readiness ticks (device only), keys from SettledEngine.readinessKey.

    fun readyKeys(context: Context): Set<String> = prefs(context).getStringSet(KEY_READY, emptySet())!!.toSet()

    fun setReady(context: Context, key: String, ready: Boolean) {
        val now = readyKeys(context).let { if (ready) it + key else it - key }
        prefs(context).edit().putStringSet(KEY_READY, now).apply()
    }

    // Letter deadlines from the document scanner (device only, never synced).

    fun letters(context: Context): List<LetterDeadline> =
        prefs(context).getString(KEY_LETTERS, null)?.let { runCatching { decodeLetters(JSONArray(it)) }.getOrNull() } ?: emptyList()

    /** Adds (or replaces, same id) a letter deadline and reschedules reminders. */
    fun addLetter(context: Context, l: LetterDeadline) {
        val now = letters(context).filter { it.id != l.id } + l
        prefs(context).edit().putString(KEY_LETTERS, encodeLetters(now).toString()).apply()
        SettledReminders.reschedule(context)
    }

    fun removeLetter(context: Context, id: String) {
        prefs(context).edit().putString(KEY_LETTERS, encodeLetters(letters(context).filter { it.id != id }).toString()).apply()
        SettledReminders.reschedule(context)
    }

    internal fun encodeLetters(list: List<LetterDeadline>): JSONArray = JSONArray().apply {
        list.forEach { l ->
            put(JSONObject().apply {
                put("id", l.id); put("date", l.date.toString()); put("title", l.title); put("quote", l.quote)
                l.sender?.let { put("sender", it) }; put("addedOn", l.addedOn.toString())
            })
        }
    }

    internal fun decodeLetters(a: JSONArray): List<LetterDeadline> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        LetterDeadline(
            id = o.getString("id"), date = LocalDate.parse(o.getString("date")), title = o.getString("title"),
            quote = o.getString("quote"), sender = o.optString("sender").takeIf { it.isNotBlank() },
            addedOn = LocalDate.parse(o.getString("addedOn")),
        )
    }

    // Quarterly check-up answers (device only), one JSON object per period such as "2026-Q4".

    fun reviewAnswers(context: Context, period: String): Map<String, Boolean> =
        prefs(context).getString(KEY_REVIEW_PREFIX + period, null)?.let { s ->
            runCatching { JSONObject(s).let { o -> o.keys().asSequence().associateWith { o.getBoolean(it) } } }.getOrNull()
        } ?: emptyMap()

    fun setReviewAnswer(context: Context, period: String, id: String, yes: Boolean) {
        val now = reviewAnswers(context, period) + (id to yes)
        prefs(context).edit().putString(KEY_REVIEW_PREFIX + period, JSONObject(now).toString()).apply()
    }

    /** True the first time it is called for [period]: the completed event fires once per check-up. */
    fun markReviewLogged(context: Context, period: String): Boolean {
        val key = KEY_REVIEW_LOGGED_PREFIX + period
        if (prefs(context).getBoolean(key, false)) return false
        prefs(context).edit().putBoolean(key, true).apply()
        return true
    }

    /** Writes the bridge doc. Called on save and on app open so nextDeadlines stays fresh. */
    fun syncProfile(context: Context, profile: SettledProfile? = null) {
        val p = profile ?: profile(context) ?: return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        // Digital ID rows stay on the device: they are not part of the bridge doc.
        val tl = SettledEngine.bridgeRows(SettledEngine.timeline(p, rules(context), LocalDate.now()))
        val next = SettledEngine.nextDeadlines(tl).map {
            mapOf("ruleId" to it.rule.id, "title" to it.rule.title, "date" to it.date.toString(), "deepLink" to it.deepLink)
        }
        val doc = profileMap(p) + mapOf(
            "nextDeadlines" to next,
            "topics" to SettledEngine.topics(tl),
            "rulesVersion" to rules(context).version,
            "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
        )
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .collection("settled").document("profile").set(doc, SetOptions.merge())
    }

    internal fun profileMap(p: SettledProfile): Map<String, Any?> = mapOf(
        "country" to p.country,
        "permitType" to p.permitType.name,
        "permitIssue" to p.permitIssue?.toString(),
        "permitExpiry" to p.permitExpiry?.toString(),
        "arrival" to p.arrival.toString(),
        "padron" to p.padron?.toString(),
        "socialSecurity" to p.socialSecurity?.toString(),
        "nationality" to p.nationality.name,
        "licenceCountry" to p.licenceCountry.name,
        "ageBracket" to p.ageBracket.name,
        "usTaxpayer" to p.usTaxpayer,
        "beckham" to p.beckham,
    )

    /** Local copy: bridge fields plus device-only fields (FNMT certificate). */
    fun encodeProfile(p: SettledProfile) = JSONObject((profileMap(p) + localOnlyMap(p)).filterValues { it != null })

    private fun localOnlyMap(p: SettledProfile): Map<String, Any?> = mapOf(
        "fnmtExpiry" to p.fnmtExpiry?.toString(),
        "fnmtKind" to p.fnmtKind.name,
        "familyMembers" to p.familyMembers,
    )

    fun decodeProfile(o: JSONObject): SettledProfile {
        fun d(k: String) = o.optString(k).ifBlank { null }?.let(LocalDate::parse)
        return SettledProfile(
            country = o.optString("country", "ES"),
            permitType = PermitType.valueOf(o.getString("permitType")),
            permitIssue = d("permitIssue"), permitExpiry = d("permitExpiry"),
            arrival = d("arrival")!!, padron = d("padron"), socialSecurity = d("socialSecurity"),
            nationality = Nationality.valueOf(o.getString("nationality")),
            licenceCountry = LicenceCountry.valueOf(o.optString("licenceCountry", "NONE")),
            ageBracket = AgeBracket.valueOf(o.optString("ageBracket", "UNDER_65")),
            usTaxpayer = o.optBoolean("usTaxpayer"), beckham = o.optBoolean("beckham"),
            fnmtExpiry = d("fnmtExpiry"),
            fnmtKind = runCatching { FnmtKind.valueOf(o.optString("fnmtKind", "UNKNOWN")) }.getOrDefault(FnmtKind.UNKNOWN),
            familyMembers = o.optInt("familyMembers", 0),
        )
    }

    // Trips (private by default)

    fun trips(context: Context): List<Trip> {
        val raw = prefs(context).getString(KEY_TRIPS, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val t = a.getJSONObject(i)
                Trip(t.getString("id"), LocalDate.parse(t.getString("left")), t.optString("returned").ifBlank { null }?.let(LocalDate::parse))
            }
        }.getOrDefault(emptyList()).sortedByDescending { it.left }
    }

    fun newTripId(): String = UUID.randomUUID().toString()

    fun saveTrips(context: Context, trips: List<Trip>) {
        val a = JSONArray()
        trips.forEach { t -> a.put(JSONObject().put("id", t.id).put("left", t.left.toString()).put("returned", t.returned?.toString() ?: "")) }
        prefs(context).edit().putString(KEY_TRIPS, a.toString()).apply()
        if (isBackupOn(context)) backupTrips(context, trips)
    }

    fun isBackupOn(context: Context) = prefs(context).getBoolean(KEY_BACKUP, false)

    fun setBackup(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_BACKUP, on).apply()
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val ref = FirebaseFirestore.getInstance().collection("users").document(uid).collection("settled").document("trips")
        if (on) backupTrips(context, trips(context)) else ref.delete()
    }

    private fun backupTrips(context: Context, trips: List<Trip>) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        FirebaseFirestore.getInstance().collection("users").document(uid).collection("settled").document("trips")
            .set(mapOf("trips" to trips.map { mapOf("id" to it.id, "left" to it.left.toString(), "returned" to it.returned?.toString()) }))
    }
}
