package app.meshmap.design

import java.util.Calendar

internal actual fun localTime(unixMs: Long): LocalTime = Calendar.getInstance().run {
    timeInMillis = unixMs
    LocalTime(get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH), get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE))
}
