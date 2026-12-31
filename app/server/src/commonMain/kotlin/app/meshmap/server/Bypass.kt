package app.meshmap.server

import app.meshmap.net.Http

/** Дорога к серверу мимо VPN. На iPhone её нет: система не пускает приложение в обход. */
public interface Bypass {
    /** VPN включён, пробовать стоит обе дороги. */
    public val isNeeded: Boolean
    public val http: Http
}
