package pl.pacek.pomiarar

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Projekt w formacie aplikacji webowej (pomiarAR.v3) + link #import=. */
object Export {
    const val WEB_URL = "https://appassets.androidplatform.net/assets/index.html" // rzut wbudowany w apkę, działa offline

    fun projectJson(m: Measure, roomName: String): JSONObject {
        val pts = JSONArray(); m.roomPts.forEach { pts.put(JSONObject().put("x", it.x).put("z", it.z)) }
        val lens = JSONObject(); val src = JSONObject()
        for (k in m.roomPts.indices) { val f = m.wallFrame(k); lens.put(k.toString(), Measure.r1(f.len)); src.put(k.toString(), "ar") }
        val room = JSONObject().put("name", roomName).put("H", m.H ?: 260.0).put("Hlocked", m.H != null).put("Hsrc", if (m.H != null) "ar" else JSONObject.NULL).put("ortho", m.ortho).put("pts", pts).put("lens", lens).put("src", src)
        val els = JSONArray()
        m.elements.forEachIndexed { i, e -> els.put(JSONObject().put("id", "a${System.currentTimeMillis().toString(36)}$i").put("type", e.type).put("surf", e.surf).put("name", e.name).put("note", e.note).put("fromAR", true).put("x", e.x).put("y", e.y).put("w", e.w).put("h", e.h)) }
        return JSONObject().put("v", 3).put("room", room).put("photos", JSONArray()).put("elements", els).put("measures", JSONArray()).put("ui", JSONObject().put("step", "plan"))
    }

    fun importUrl(json: JSONObject): String {
        val b = Base64.encodeToString(json.toString().toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return WEB_URL + "#import=" + b
    }
}
