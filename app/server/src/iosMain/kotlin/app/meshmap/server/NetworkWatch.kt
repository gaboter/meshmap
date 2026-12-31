package app.meshmap.server

import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_monitor_t
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_queue_create

/** Слежение кончается вместе с приложением. Ссылку держим, чтобы оно не кончилось раньше. */
private var watching: nw_path_monitor_t = null

/** Торопит [link], когда у телефона появляется или меняется сеть. */
public fun watchNetwork(link: ServerLink) {
    val monitor = nw_path_monitor_create()
    nw_path_monitor_set_queue(monitor, dispatch_queue_create("meshmap-network", null))
    nw_path_monitor_set_update_handler(monitor) { path ->
        if (nw_path_get_status(path) == nw_path_status_satisfied) link.hurry()
    }
    nw_path_monitor_start(monitor)
    watching = monitor
}
