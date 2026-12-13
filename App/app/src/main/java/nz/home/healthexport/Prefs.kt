package nz.home.healthexport

import android.content.Context

/** Small persistent state: Drive IDs and the last run's result. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("healthexport", Context.MODE_PRIVATE)

    var folderId: String?
        get() = sp.getString("folderId", null)
        set(v) = sp.edit().putString("folderId", v).apply()

    var account: String?
        get() = sp.getString("account", null)
        set(v) = sp.edit().putString("account", v).apply()

    /** Daily export time, local wall-clock time. Default 09:00. */
    var exportHour: Int
        get() = sp.getInt("exportHour", 9)
        set(v) = sp.edit().putInt("exportHour", v).apply()
    var exportMinute: Int
        get() = sp.getInt("exportMinute", 0)
        set(v) = sp.edit().putInt("exportMinute", v).apply()

    fun fileId(name: String): String? = sp.getString("file:$name", null)
    fun setFileId(name: String, id: String?) = sp.edit().putString("file:$name", id).apply()

    var lastRunTime: String?
        get() = sp.getString("lastRunTime", null)
        set(v) = sp.edit().putString("lastRunTime", v).apply()
    var lastRunTrigger: String?
        get() = sp.getString("lastRunTrigger", null)
        set(v) = sp.edit().putString("lastRunTrigger", v).apply()
    var lastRunResult: String?
        get() = sp.getString("lastRunResult", null)
        set(v) = sp.edit().putString("lastRunResult", v).apply()
    var lastRunMessage: String?
        get() = sp.getString("lastRunMessage", null)
        set(v) = sp.edit().putString("lastRunMessage", v).apply()
}
