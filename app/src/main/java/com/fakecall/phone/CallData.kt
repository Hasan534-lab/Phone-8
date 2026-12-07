package com.fakecall.phone

import android.content.Context
import org.json.JSONObject
import kotlin.random.Random

/** The settings and contacts that the web page pushes to the phone, used when the app is closed. */
object CallData {
    private fun prefs(c: Context) = c.getSharedPreferences("cd", Context.MODE_PRIVATE)

    fun save(c: Context, json: String) {
        prefs(c).edit().putString("d", json).apply()
    }

    private fun load(c: Context): JSONObject =
        try { JSONObject(prefs(c).getString("d", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }

    /** Picks the contact for a call and returns everything the banner / call screen needs. */
    fun pick(c: Context): JSONObject {
        val d = load(c)
        val list = d.optJSONArray("contacts")
        var contact: JSONObject? = null
        if (d.optBoolean("force") && d.optJSONObject("cur") != null) {
            contact = d.getJSONObject("cur")
            d.put("force", false)
            save(c, d.toString())
        } else if (d.optBoolean("rnd") && list != null && list.length() > 0) {
            contact = list.optJSONObject(Random.nextInt(list.length()))
        } else {
            contact = d.optJSONObject("cur") ?: list?.optJSONObject(0)
        }
        if (contact == null) contact = JSONObject().put("name", "Unknown").put("num", "").put("photo", "")
        return JSONObject()
            .put("contact", contact)
            .put("theme", d.optString("theme", "huawei"))
            .put("region", d.optString("region", ""))
            .put("carrier", d.optString("carrier", ""))
            .put("hideNum", d.optBoolean("hideNum", false))
            .put("ringLimit", d.optInt("ringLimit", 0))
    }
}
