package app.meshmap.engine

/**
 * Ядро приложения. Принимает события, отдаёт действия и снимок состояния.
 *
 * Вызывать из одного потока: ядро само решает, что делать, но ничего не делает параллельно.
 */
public interface MeshEngine : AutoCloseable {
    /** Продолжает игру, которая шла, когда приложение закрылось. */
    public fun restore(): Outcome

    public fun dispatch(event: Event): Outcome

    public fun snapshot(): Snapshot

    /** Точки одного трека по порядку. */
    public fun track(id: Long): List<TrackPoint>

    /** Рисунок чужой метки или `null`, если он ещё не пришёл. */
    public fun picture(id: String): ByteArray?

    public fun links(): Links

    /** `null`: это не код отряда и не ссылка на сервер. Ничего не меняет. */
    public fun readCode(code: String): CodeContent?
}
