package app.meshmap.feature.game

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/** Системные вопросы игроку. Как их задать, знает само приложение. */
public interface DeviceControls {
    /** Не отберёт ли система GPS, когда экран погаснет. Меняется, когда игрок ответил системе. */
    public val worksInBackground: Boolean

    /** Включить Bluetooth или разрешить доступ к нему. */
    public fun enableBluetooth()

    /** Включить GPS или разрешить доступ к нему. */
    public fun enableGps()

    /** Попросить систему не ограничивать приложение ради батареи. */
    public fun allowBackground()

    /** Держать экран вертикально или горизонтально, как бы ни лежал телефон. `null`: снова поворачивается сам. */
    public fun holdScreen(landscape: Boolean?)

    /** Спросить всё недостающее сразу, один раз при входе в игру. */
    public fun prepare(withBluetooth: Boolean)
}

public val LocalDeviceControls: ProvidableCompositionLocal<DeviceControls> =
    staticCompositionLocalOf { error("Приложение не передало DeviceControls") }
