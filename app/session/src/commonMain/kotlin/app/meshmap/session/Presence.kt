package app.meshmap.session

import kotlinx.coroutines.flow.Flow

/** Держит приложение живым с погашенным экраном, пока идёт игра, и показывает её уведомление. */
public interface Presence {
    /** Номер состояния, которое игрок выбрал кнопкой уведомления. */
    public val vitals: Flow<Int>

    /** Игрок нажал «Закрыть» в уведомлении. */
    public val quits: Flow<Unit>

    /** `null`: игры нет, фоновая работа не нужна. */
    public fun show(notice: Notice?)

    /** Игрок открыл приложение или что-то разрешил. */
    public fun refresh()

    /** Закрывает приложение целиком. */
    public fun turnOff()
}
