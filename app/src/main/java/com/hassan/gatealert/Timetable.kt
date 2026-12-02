package com.hassan.gatealert

import java.util.Calendar

/** One passenger train at Karaikal station. Times "HH:MM"; kv = times at Karai-Kovilpathu (Mayavaram line). */
data class Train(
    val no: String,
    val name: String,
    val arr: String?,
    val dep: String?,
    val days: Set<Int>? = null,          // Calendar.SUNDAY=1 ... null = daily
    val kv: Pair<String, String>? = null
)

data class Window(val train: Train, val closeAt: Long, val openAt: Long)

data class GateInfo(val id: String, val name: String, val ta: String, val line: String, val skip: Set<String>)

object Timetable {
    val TRAINS = listOf(
        Train("16175", "Chennai → Velankanni Exp", "03:06", "03:08"),
        Train("16530", "Karaikal → Bengaluru Exp", null, "04:50"),
        Train("76825", "Karaikal → Trichy DEMU", null, "06:35"),
        Train("56008", "Velankanni → Mayiladuthurai Pass", "07:29", "07:30", kv = "07:35" to "07:36"),
        Train("76804", "Thanjavur → Karaikal DEMU", "09:30", null),
        Train("76805", "Karaikal → Velankanni DEMU", null, "09:40"),
        Train("56818", "Trichy → Karaikal Pass", "10:55", null),
        Train("56009", "Mayiladuthurai → Karaikal Pass", "11:05", null, kv = "10:32" to "10:33"),
        Train("16188", "Ernakulam → Karaikal Exp", "11:45", null),
        Train("56010", "Karaikal → Mayiladuthurai Pass", null, "12:45", kv = "12:50" to "12:51"),
        Train("56817", "Karaikal → Thanjavur Pass", null, "13:00"),
        Train("76820", "Trichy → Karaikal DEMU", "13:40", null),
        Train("11018", "Karaikal → Mumbai LTT Exp", null, "14:20", setOf(Calendar.MONDAY)),
        Train("76819", "Karaikal → Trichy DEMU", null, "14:55"),
        Train("16187", "Karaikal → Ernakulam Exp", null, "16:30"),
        Train("76806", "Velankanni → Karaikal DEMU", "17:40", null),
        Train("56007", "Mayiladuthurai → Velankanni Pass", "17:48", "17:50", kv = "17:41" to "17:42"),
        Train("76803", "Karaikal → Thanjavur DEMU", null, "18:10"),
        Train("11017", "Mumbai LTT → Karaikal Exp", "18:55", null, setOf(Calendar.SUNDAY)),
        Train("76826", "Trichy → Karaikal DEMU", "21:20", null),
        Train("16529", "Bengaluru → Karaikal Exp", "22:35", null),
        Train("16176", "Velankanni → Chennai Exp", "22:38", "22:40"),
    )

    private fun mm(s: String): Int { val p = s.split(":"); return p[0].toInt() * 60 + p[1].toInt() }

    /** Same rule as the web app: close ~10 min before arrival / ~5 min before departure. */
    fun windows(g: GateInfo, now: Long): List<Window> {
        val out = mutableListOf<Window>()
        val mv = g.line == "mv"
        for (d in 0..1) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, d)
            }
            val base = cal.timeInMillis
            val wd = cal.get(Calendar.DAY_OF_WEEK)
            for (t in TRAINS) {
                if (t.days != null && wd !in t.days) continue
                if (t.no in g.skip) continue
                if (mv && t.kv == null) continue
                var c = if (t.arr != null) mm(t.arr) - 10 else mm(t.dep!!) - 5
                var o = if (t.dep != null) mm(t.dep) + 6 else mm(t.arr!!) + 3
                if (mv && t.kv != null) {
                    val k0 = mm(t.kv.first); val k1 = mm(t.kv.second)
                    if (t.arr != null && k0 < mm(t.arr)) { c = k1 - 2; o = minOf(mm(t.arr) + 3, k1 + 12) }
                    else { c = mm(t.dep!!) - 5; o = k0 + 2 }
                }
                out += Window(t, base + c * 60_000L, base + o * 60_000L)
            }
        }
        return out.filter { it.openAt > now }.sortedBy { it.closeAt }
    }
}
