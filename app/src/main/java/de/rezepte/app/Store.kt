package de.rezepte.app

import android.content.Context
import org.json.JSONObject

/** Lokale Ablage auf dem Handy (SharedPreferences). Die App funktioniert damit auch ohne Netz. */
object Store {
    private const val PREFS = "rezepte"
    private fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadDb(c: Context): Db {
        val raw = p(c).getString("db", null) ?: return Defaults.db()
        return runCatching { DbJson.fromJson(JSONObject(raw)) }.getOrNull() ?: Defaults.db()
    }

    fun saveDb(c: Context, db: Db) {
        p(c).edit().putString("db", DbJson.toJson(db).toString()).apply()
    }

    fun getString(c: Context, key: String, def: String = ""): String = p(c).getString(key, def) ?: def
    fun putString(c: Context, key: String, v: String) = p(c).edit().putString(key, v).apply()
    fun getStringSet(c: Context, key: String): Set<String> = p(c).getStringSet(key, emptySet()) ?: emptySet()
    fun addToStringSet(c: Context, key: String, v: String) =
        p(c).edit().putStringSet(key, HashSet(getStringSet(c, key)) + v).apply()
    fun getBool(c: Context, key: String, def: Boolean): Boolean = p(c).getBoolean(key, def)
    fun putBool(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()
}
