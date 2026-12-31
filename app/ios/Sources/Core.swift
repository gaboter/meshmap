import Foundation
import Meshmap
import MeshmapCore

/// Ядро на Rust. Kotlin сам вызвать его не может, поэтому между ними стоит этот класс.
final class RustCore: CoreCalls {
    func open(path: String) -> CoreReply {
        read(meshmap_open(path))
    }

    func restore(handle: Int64, unixMs: Int64, steadyMs: Int64) -> CoreReply {
        read(meshmap_restore(handle, unixMs, steadyMs))
    }

    func dispatch(handle: Int64, unixMs: Int64, steadyMs: Int64, event: String) -> CoreReply {
        read(meshmap_dispatch(handle, unixMs, steadyMs, event))
    }

    func snapshot(handle: Int64, unixMs: Int64, steadyMs: Int64) -> CoreReply {
        read(meshmap_snapshot(handle, unixMs, steadyMs))
    }

    func answer(handle: Int64, unixMs: Int64, steadyMs: Int64, query: String) -> CoreReply {
        read(meshmap_answer(handle, unixMs, steadyMs, query))
    }

    func close(handle: Int64) {
        meshmap_close(handle)
    }

    private func read(_ reply: MeshmapReply) -> CoreReply {
        defer { meshmap_free(reply.text) }
        let text = reply.text.map { String(cString: $0) } ?? ""
        return CoreReply(text: text, failed: reply.failed, handle: reply.handle)
    }
}
