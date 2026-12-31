package app.meshmap.design

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970

private val UNITS =
    NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or NSCalendarUnitHour or NSCalendarUnitMinute

/** Календарь в настройках телефона бывает и не григорианским, тогда годы были бы другими. Часовой пояс берётся местный. */
internal actual fun localTime(unixMs: Long): LocalTime {
    val calendar = NSCalendar(NSCalendarIdentifierGregorian)
    val parts = calendar.components(UNITS, NSDate.dateWithTimeIntervalSince1970(unixMs / 1000.0))
    return LocalTime(parts.year.toInt(), parts.month.toInt(), parts.day.toInt(), parts.hour.toInt(), parts.minute.toInt())
}
