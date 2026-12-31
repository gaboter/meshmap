package app.meshmap.net

import platform.Foundation.NSLockingProtocol

internal inline fun <T> NSLockingProtocol.held(work: () -> T): T {
    lock()
    try {
        return work()
    } finally {
        unlock()
    }
}
