package com.domenota.medialoader.data.gapi

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.domenota.medialoader.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

/** Tokens are credentials. Never include them in logs, diagnostics or exception messages. */
data class GapiKey(
    val id: String,
    val name: String,
    val token: String,
    val enabled: Boolean,
    val builtIn: Boolean,
    val exhaustedMonth: String? = null,
    val invalid: Boolean = false,
    val pauseUntilMillis: Long = 0,
    val remaining: Int? = null,
    val monthlyLimit: Int? = null,
    val lastUsage: String? = null,
    val balanceId: String = id,
    val balanceCheckedAt: Long? = null,
) {
    override fun toString(): String = "GapiKey(id=$id, name=$name, token=••••, enabled=$enabled, " +
        "builtIn=$builtIn, exhaustedMonth=$exhaustedMonth, invalid=$invalid, pauseUntilMillis=$pauseUntilMillis)"
}

/** Dedicated Keystore encrypted preferences; a Keystore failure never falls back to plaintext. */
class GapiKeyStore internal constructor(
    private val preferences: SharedPreferences?,
    private val uiPreferences: SharedPreferences,
    private val builtins: List<GapiKey>,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(
        encryptedPreferences(context.applicationContext),
        context.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE),
        parseBuiltins(readBundledKeys(context.applicationContext)),
    )

    val storageAvailable: Boolean get() = preferences != null

    fun currentMonth(): String = YearMonth.from(Instant.ofEpochMilli(now()).atZone(ZoneOffset.UTC)).toString()

    // Public setting and private credentials are unrelated: developer mode must
    // never disable bundled keys or hide the user's selected download method.
    // Kept for callers migrated from the old developer-only settings UI.
    fun builtinAllowed(): Boolean = true

    enum class PrimaryMethod { ACCOUNT, GAPI }

    var primaryMethod: PrimaryMethod
        get() = synchronized(lock) {
            if (preferences?.getString("primary_method_ig_vk", null) == "GAPI") PrimaryMethod.GAPI else PrimaryMethod.ACCOUNT
        }
        set(value) {
            synchronized(lock) { preferences?.edit()?.putString("primary_method_ig_vk", value.name)?.commit() }
        }

    // Never inherit the old account-fallback permission as permission to spend API credits.
    var paidReserveEnabled: Boolean
        get() = synchronized(lock) { preferences?.getBoolean("paid_reserve_ig_vk", false) ?: false }
        set(value) {
            synchronized(lock) { preferences?.edit()?.putBoolean("paid_reserve_ig_vk", value)?.commit() }
        }

    internal fun permitsGapi(primary: PrimaryMethod): Boolean = synchronized(lock) {
        storageAvailable && primaryMethod == primary && (primary == PrimaryMethod.GAPI || paidReserveEnabled)
    }

    var youtubeReserveEnabled: Boolean
        get() = synchronized(lock) { preferences?.getBoolean("youtube_reserve", false) ?: false }
        set(value) {
            synchronized(lock) { preferences?.edit()?.putBoolean("youtube_reserve", value)?.commit() }
        }

    var fallbackEnabled: Boolean
        get() = preferences?.getBoolean("account_fallback", true) ?: true
        set(value) {
            synchronized(lock) { preferences?.edit()?.putBoolean("account_fallback", value)?.commit() }
        }

    fun snapshot(): List<GapiKey> = synchronized(lock) {
        val removed = preferences?.getStringSet("removed_builtins", emptySet()).orEmpty()
        val availableBuiltins = builtins.filterNot { it.id in removed }.associateBy { it.id }
        val saved = runCatching { JSONArray(preferences?.getString("keys", "[]") ?: "[]") }
            .getOrElse { JSONArray() }
        val keys = mutableListOf<GapiKey>()
        for (index in 0 until saved.length()) {
            val item = saved.optJSONObject(index) ?: continue
            val id = item.optString("id")
            val builtin = item.optBoolean("builtIn")
            val definition = if (builtin) availableBuiltins[id] ?: continue else null
            val token = definition?.token ?: item.optString("key")
            if (id.isBlank() || token.isBlank()) continue
            keys += GapiKey(
                id, item.optString("name").ifBlank { definition?.name ?: "Ключ GAPI" }, token,
                item.optBoolean("enabled", true), builtin,
                item.optString("exhaustedMonth").takeIf { it.isNotBlank() },
                item.optBoolean("invalid"), item.optLong("pauseUntilMillis"),
            )
        }
        availableBuiltins.values.filterNot { builtin -> keys.any { it.id == builtin.id } }
            .forEach(keys::add)
        keys.distinctBy { it.id }.distinctBy { it.token }.map { key ->
            val balanceId = preferences?.getString("balance:${key.id}", key.id) ?: key.id
            val usage = readUsage(balanceId)
            val builtinIndex = builtins.indexOfFirst { it.id == key.id }
            val month = currentMonth()
            val manual = usage.optBoolean("manual")
            val limit = usage.optInt("limit",-1).takeIf { it > 0 } ?: if (builtinIndex in 0..1) 200 else null
            // These are the user's November estimated balances, not a change to the
            // service's 200-credit monthly allowance. Other months reset normally.
            val seed = if (!manual && month == "2026-11") {
                when (builtinIndex) { 0 -> 112; 1 -> 200; else -> null }
            } else limit
            val recorded = if (usage.optString("month") == month && usage.has("remaining"))
                usage.optInt("remaining").takeIf { it >= 0 } else null
            val remaining = when {
                !manual && builtinIndex == 0 && month == "2026-11" && recorded != null ->
                    novemberFirstKeyBalance(key.id, usage, recorded)
                else -> recorded ?: seed
            }
            val uncertain = usage.optString("month") == month && usage.optBoolean("uncertain")
            key.copy(remaining = if (key.exhaustedMonth == month && !manual) 0 else if (uncertain) null else remaining,
                exhaustedMonth = if (manual) usage.optString("exhaustedMonth").takeIf { it.isNotBlank() } else key.exhaustedMonth,
                monthlyLimit = limit, lastUsage = usage.optString("last").takeIf { it.isNotBlank() },
                balanceId = balanceId, balanceCheckedAt = usage.optLong("checkedAt").takeIf { it > 0 })
        }
    }

    /**
     * The earlier QA used the last reported November balance of 156. The user's
     * newer reported balance is 112, and local requests may ALREADY have reduced
     * the stored 156. Clamp the previous estimate to 112, never subtract 44 again:
     * that would double-count requests. Match by stable builtin ID, not UI order.
     *
     * The marker is written atomically with the adjusted balance. If encrypted
     * storage cannot persist the correction, fail closed instead of reusing an
     * overstated allowance. No credential values are read or logged here.
     */
    private fun novemberFirstKeyBalance(id: String, usage: JSONObject, recorded: Int): Int {
        if (usage.optInt("seedBaseline") == 112) return recorded.coerceIn(0, 112)
        val adjusted = recorded.coerceIn(0, 112)
        val migrated = JSONObject(usage.toString()).put("remaining", adjusted)
            .put("seedBaseline", 112)
        val saved = preferences?.edit()?.putString("usage:$id", migrated.toString())?.commit() == true
        return if (saved) adjusted else 0
    }

    private fun readUsage(id: String): JSONObject = runCatching {
        JSONObject(preferences?.getString("usage:$id", "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    /** Manual baseline; shared accounts are explicitly selected, never inferred from token text. */
    fun setBalance(id: String, limit: Int, remaining: Int, sharedWith: String? = null): Boolean = synchronized(lock) {
        val prefs = preferences ?: return false
        if (limit <= 0 || remaining !in 0..limit) return false
        val keys = snapshot()
        val key = keys.firstOrNull { it.id == id } ?: return false
        val other = sharedWith?.let { target -> keys.firstOrNull { it.id == target && it.id != id } ?: return false }
        val balanceId = other?.balanceId ?: if (keys.any { it.id != id && it.balanceId == key.balanceId }) "account-${UUID.randomUUID()}" else key.balanceId
        val usage = readUsage(balanceId).put("manual",true).put("limit",limit)
            .put("month",currentMonth()).put("remaining",remaining).put("checkedAt",now()).put("uncertain",false)
            .put("exhaustedMonth", if (remaining == 0) currentMonth() else "")
        if (!prefs.edit().putString("balance:$id",balanceId).putString("usage:$balanceId",usage.toString()).commit()) return false
        true
    }

    fun eligible(): List<GapiKey> {
        if (!storageAvailable) return emptyList()
        val month = currentMonth()
        val time = now()
        // A locally exhausted balance is a definitive no-go for this month.
        // The list preserves the user's priority, so key #1 precedes key #2.
        return snapshot().filter {
            it.enabled && !it.invalid && it.exhaustedMonth != month &&
                it.pauseUntilMillis <= time && (it.remaining == null || it.remaining > 0)
        }
    }

    /** Earliest scheduled recovery for a currently enabled key, including monthly quota reset. */
    fun nextAvailableAtMillis(): Long? {
        if (!storageAvailable) return null
        val time = now()
        val month = currentMonth()
        val nextMonth = YearMonth.parse(month).plusMonths(1).atDay(1)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return snapshot().asSequence().filter {
            it.enabled && !it.invalid
        }.map {
            maxOf(it.pauseUntilMillis,
                if (it.exhaustedMonth == month || it.remaining == 0) nextMonth else 0L)
        }.filter { it > time }.minOrNull()
    }

    fun add(name: String, token: String): Boolean = synchronized(lock) {
        val cleanToken = token.trim()
        val cleanName = name.trim()
        if (cleanName.isBlank() || cleanToken.isBlank() || cleanToken.any(Char::isWhitespace)) return false
        val keys = snapshot()
        // Removed builtin credentials must not bypass their visibility gate when pasted as custom keys.
        if (keys.any { it.token == cleanToken } || builtins.any { it.token == cleanToken }) return false
        persist(keys + GapiKey("custom-${UUID.randomUUID()}", cleanName.take(80), cleanToken, true, false))
    }

    fun rename(id: String, name: String): Boolean {
        val clean = name.trim().take(80)
        if (clean.isBlank()) return false
        return update(id) { it.copy(name = clean) }
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean = update(id) { it.copy(enabled = enabled) }

    fun remove(id: String): Boolean = synchronized(lock) {
        val keys = snapshot()
        val key = keys.firstOrNull { it.id == id } ?: return false
        val removed = preferences?.getStringSet("removed_builtins", emptySet()).orEmpty().toMutableSet()
        if (key.builtIn) removed += id
        persist(keys.filterNot { it.id == id }, removed)
    }

    /** Negative offsets raise priority, positive offsets lower it. */
    fun move(id: String, offset: Int): Boolean = synchronized(lock) {
        val keys = snapshot().toMutableList()
        val from = keys.indexOfFirst { it.id == id }
        if (from < 0) return false
        val to = (from + offset).coerceIn(0, keys.lastIndex)
        if (from == to) return true
        keys.add(to, keys.removeAt(from))
        persist(keys)
    }

    fun resetStatus(id: String): Boolean = update(id) {
        it.copy(invalid = false, exhaustedMonth = null, pauseUntilMillis = 0L)
    }

    fun markExhausted(id: String) = synchronized(lock) {
        update(id) { it.copy(exhaustedMonth = currentMonth()) }
        val balanceId = snapshot().firstOrNull { it.id == id }?.balanceId ?: id
        val usage = readUsage(balanceId)
        usage.put("month", currentMonth()).put("remaining", 0).put("exhaustedMonth",currentMonth())
        preferences?.edit()?.putString("usage:$balanceId", usage.toString())?.commit()
        Unit
    }
    fun markInvalid(id: String) { update(id) { it.copy(invalid = true) } }
    fun pause(id: String, untilMillis: Long) {
        update(id) { it.copy(pauseUntilMillis = maxOf(it.pauseUntilMillis, untilMillis)) }
    }
    fun markSuccess(id: String) { update(id) { it.copy(pauseUntilMillis = 0L) } }

    /** All actual HTTP calls pass here, including retries and successful-but-unparseable replies. */
    internal suspend fun request(path: String, token: String): com.domenota.medialoader.core.provider.GapiResponse {
        val response = try {
            com.domenota.medialoader.core.provider.fetchGapi(path, token)
        } catch (e: kotlinx.coroutines.CancellationException) {
            recordResponse(path, token, null)
            throw e
        } catch (e: Exception) {
            recordResponse(path, token, null)
            throw e
        }
        recordResponse(path, token, response.status)
        return response
    }

    internal fun recordResponse(path: String, token: String, status: Int?) {
        synchronized(lock) {
            val key = snapshot().firstOrNull { it.token == token }
            if (key != null) {
                val endpoint = path.substringBefore('?')
                val cost = GapiUsagePolicy.cost(path, status ?: 0)
                val remaining = key.remaining?.let { (it - cost).coerceAtLeast(0) }
                val source = when {
                    endpoint.contains("instagram") -> "Instagram"
                    endpoint.contains("youtube") -> "YouTube"
                    endpoint.endsWith("/vk") -> "VK"
                    else -> "GAPI"
                }
                val uncertain = GapiUsagePolicy.uncertainYouTubeCharge(path, status)
                val last = "${java.time.Instant.ofEpochMilli(now())} · $source · ${status?.let { "HTTP $it · расход ${if (uncertain) "неизвестен" else cost}" } ?: "Ответ не получен · расход неизвестен"}"
                val usage = readUsage(key.balanceId)
                if (usage.optString("month") != currentMonth()) usage.put("uncertain", false)
                usage.put("month", currentMonth()).put("last", last)
                if (uncertain) usage.put("uncertain", true)
                if (remaining != null) usage.put("remaining", remaining)
                // New November usage must never be mistaken for a legacy 156 seed.
                if (!usage.optBoolean("manual") && builtins.indexOfFirst { it.id == key.id } == 0 &&
                    currentMonth() == "2026-11") usage.put("seedBaseline", 112)
                val saved = preferences?.edit()?.putString("usage:${key.balanceId}", usage.toString())?.commit() == true
                com.domenota.medialoader.core.logging.AppLog.i("GapiUsage",
                    "method=gapi · keyId=${key.id} · endpoint=$endpoint · status=${status ?: "unconfirmed"} · cost=${if (uncertain) "unknown" else cost} · remaining=${if (uncertain) "unknown" else remaining ?: "unknown"} · saved=$saved")
            }
        }
    }

    private fun update(id: String, transform: (GapiKey) -> GapiKey): Boolean = synchronized(lock) {
        val keys = snapshot()
        if (keys.none { it.id == id }) return false
        persist(keys.map { if (it.id == id) transform(it) else it })
    }

    private fun persist(keys: List<GapiKey>, removed: Set<String>? = null): Boolean {
        val prefs = preferences ?: return false
        val array = JSONArray()
        keys.forEach { key ->
            array.put(JSONObject().apply {
                put("id", key.id); put("name", key.name); put("enabled", key.enabled)
                put("builtIn", key.builtIn)
                // BuildConfig already supplies builtin secrets; save only their settings and status.
                if (!key.builtIn) put("key", key.token)
                put("exhaustedMonth", key.exhaustedMonth ?: "")
                put("invalid", key.invalid); put("pauseUntilMillis", key.pauseUntilMillis)
            })
        }
        return runCatching {
            prefs.edit().putString("keys", array.toString()).apply {
                if (removed != null) putStringSet("removed_builtins", removed)
            }.commit()
        }.getOrDefault(false)
    }

    private companion object {
        val lock = Any()
        fun encryptedPreferences(context: Context): SharedPreferences? = runCatching {
            EncryptedSharedPreferences.create(
                context, "gapi_credentials",
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull()

        /**
         * The final QA APK receives a private asset immediately before local signing.
         * Source control and public CI artifacts contain no API credentials.
         * A locally configured developer build may still use BuildConfig as before.
         */
        private fun readBundledKeys(context: Context): String {
            val assetJson = runCatching {
                context.assets.open("gapi-builtin-keys.json").bufferedReader(Charsets.UTF_8).use {
                    it.readText().takeIf { json -> json.length in 2..16_384 }
                }
            }.getOrNull()
            return assetJson ?: BuildConfig.GAPI_BUILTIN_KEYS_JSON
        }

        fun parseBuiltins(raw: String): List<GapiKey> = runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").trim()
                val token = item.optString("key").trim()
                if (id.isBlank() || token.isBlank()) null else GapiKey(
                    id, item.optString("name").ifBlank { "Встроенный ключ ${index + 1}" }, token, true, true,
                )
            }.distinctBy { it.id }.distinctBy { it.token }
        }.getOrDefault(emptyList())
    }
}
