package app.sorakurabe.data

import android.content.Context

/** いま選ばれている地域（アプリ・ウィジェット・通知で共通） */
object CityPrefs {
    const val FILE = "sorakurabe"
    const val KEY_CITY = "city"

    fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun current(ctx: Context): City {
        val p = prefs(ctx)
        val id = p.getString(KEY_CITY, null)
        if (id == HERE_ID) cachedHere(ctx)?.let { return it }
        if (id?.startsWith(PLACE_PREFIX) == true) {
            val code = id.removePrefix(PLACE_PREFIX)
            PlaceStore(p).find(code)?.let { sv -> Municipalities.load(ctx)[code]?.let { return it.toCity(sv.lat, sv.lon) } }
        }
        return cityOf(id)
    }

    fun cachedHere(ctx: Context): City? {
        val p = prefs(ctx)
        val name = p.getString("here_name", null) ?: return null
        return City(
            HERE_ID, name,
            p.getString("here_tenki", null) ?: return null,
            p.getString("here_yahoo", null) ?: return null,
            p.getString("here_ycity", null) ?: return null,
            p.getString("here_lat", null)?.toDoubleOrNull() ?: return null,
            p.getString("here_lon", null)?.toDoubleOrNull() ?: return null,
        )
    }
}
