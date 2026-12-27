package io.github.fate_grand_automata.capture

// #952, docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
object RustCaptureEngine {
    external fun open(root: String): ByteArray?
    external fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray?
    external fun release(handle: Long): ByteArray?
    external fun diagnose(handle: Long, server: String, now: Long): ByteArray?
    external fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long): ByteArray?
    external fun writeRoster(handle: Long): ByteArray?
    external fun merge(
        handle: Long,
        id: String,
        loadPrevious: Boolean,
        inIndex: Boolean,
        current: Boolean,
        now: Long,
        exact: Boolean,
    ): ByteArray?
    external fun run(handle: Long, server: String?, now: Long): ByteArray?
    external fun outside(handle: Long, server: String?, servers: Array<String>, now: Long, periodId: String): ByteArray?
    external fun effect(index: Int): ByteArray?
    external fun stoppedAt(index: Int): ByteArray?
    external fun outsideLoad(ids: Array<String>): ByteArray?
    external fun restore(index: Int, summaryTime: Long, current: Boolean): ByteArray?
    external fun outsideSetRunning(value: Boolean, now: Long): ByteArray?
    external fun outsideScriptStart(battle: Boolean, server: String, servers: Array<String>, now: Long): ByteArray?
    external fun outsideScriptEnd(): ByteArray?
    external fun outsideServiceStop(now: Long): ByteArray?
    external fun outsideDelete(id: String): ByteArray?
    external fun outsideClear(): ByteArray?
    external fun outsideDeleteEntry(entryId: String): ByteArray?
    external fun outsidePublish(): ByteArray?
    external fun outsideAccounts(): ByteArray?
    external fun runSetRunning(
        value: Boolean,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ): ByteArray?
    external fun runStart(
        vpnRunning: Boolean,
        server: String,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ): ByteArray?
    external fun runStopCollection(ids: Array<String>, current: Array<String>, serverCurrent: Array<String>): ByteArray?
    external fun runFinish(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
    ): ByteArray?
    external fun runFinishPart(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
        part: Int,
    ): ByteArray?
    external fun runDiscard(): ByteArray?
    external fun adoptFolder(name: String, now: Long): ByteArray?
    external fun load(): ByteArray?
    external fun loadFolder(name: String): ByteArray?
    external fun writeDiagnostic(handle: Long): ByteArray?
    external fun prefetch(id: String): ByteArray?
    external fun saveState(id: String): ByteArray?
    external fun retain(keep: Array<String>): ByteArray?
    external fun dropAccount(id: String): ByteArray?
    external fun clearAccounts(): ByteArray?
    external fun readSummary(id: String, generation: Long): ByteArray?
    external fun readState(id: String, known: Long, disk: Boolean): ByteArray?
    external fun readEventState(id: String, known: Long, disk: Boolean, query: Int): ByteArray?
    external fun status(): ByteArray?
}

interface CaptureEngineNative {
    fun loadLibrary(): String?
    fun open(root: String): ByteArray?
    fun parse(path: String, payload: ByteArray, contentEncoding: String?): ByteArray?
    fun release(handle: Long): ByteArray?
    fun diagnose(handle: Long, server: String, now: Long): ByteArray?
    fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long): ByteArray?
    fun writeRoster(handle: Long): ByteArray?
    fun merge(
        handle: Long,
        id: String,
        loadPrevious: Boolean,
        inIndex: Boolean,
        current: Boolean,
        now: Long,
        exact: Boolean,
    ): ByteArray?
    fun run(handle: Long, server: String?, now: Long): ByteArray?
    fun outside(handle: Long, server: String?, servers: Array<String>, now: Long, periodId: String): ByteArray?
    fun effect(index: Int): ByteArray?
    fun stoppedAt(index: Int): ByteArray?
    fun outsideLoad(ids: Array<String>): ByteArray?
    fun restore(index: Int, summaryTime: Long, current: Boolean): ByteArray?
    fun outsideSetRunning(value: Boolean, now: Long): ByteArray?
    fun outsideScriptStart(battle: Boolean, server: String, servers: Array<String>, now: Long): ByteArray?
    fun outsideScriptEnd(): ByteArray?
    fun outsideServiceStop(now: Long): ByteArray?
    fun outsideDelete(id: String): ByteArray?
    fun outsideClear(): ByteArray?
    fun outsideDeleteEntry(entryId: String): ByteArray?
    fun outsidePublish(): ByteArray?
    fun outsideAccounts(): ByteArray?
    fun runSetRunning(
        value: Boolean,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ): ByteArray?
    fun runStart(
        vpnRunning: Boolean,
        server: String,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ): ByteArray?
    fun runStopCollection(ids: Array<String>, current: Array<String>, serverCurrent: Array<String>): ByteArray?
    fun runFinish(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
    ): ByteArray?
    fun runFinishPart(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
        part: Int,
    ): ByteArray?
    fun runDiscard(): ByteArray?
    fun adoptFolder(name: String, now: Long): ByteArray?
    fun load(): ByteArray?
    fun loadFolder(name: String): ByteArray?
    fun writeDiagnostic(handle: Long): ByteArray?
    fun prefetch(id: String): ByteArray?
    fun saveState(id: String): ByteArray?
    fun retain(keep: Array<String>): ByteArray?
    fun dropAccount(id: String): ByteArray?
    fun clearAccounts(): ByteArray?
    fun readSummary(id: String, generation: Long): ByteArray?
    fun readState(id: String, known: Long, disk: Boolean): ByteArray?
    fun readEventState(id: String, known: Long, disk: Boolean, query: Int): ByteArray?
    fun status(): ByteArray?
}

object RustCaptureEngineNative : CaptureEngineNative {
    override fun loadLibrary(): String? = RustCaptureNative.loadLibrary()
    override fun open(root: String) = RustCaptureEngine.open(root)
    override fun parse(path: String, payload: ByteArray, contentEncoding: String?) =
        RustCaptureEngine.parse(path, payload, contentEncoding)
    override fun release(handle: Long) = RustCaptureEngine.release(handle)
    override fun diagnose(handle: Long, server: String, now: Long) = RustCaptureEngine.diagnose(handle, server, now)
    override fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long) =
        RustCaptureEngine.roster(handle, id, hasRoster, allowNew, now)
    override fun writeRoster(handle: Long) = RustCaptureEngine.writeRoster(handle)
    override fun merge(
        handle: Long,
        id: String,
        loadPrevious: Boolean,
        inIndex: Boolean,
        current: Boolean,
        now: Long,
        exact: Boolean,
    ) = RustCaptureEngine.merge(handle, id, loadPrevious, inIndex, current, now, exact)
    override fun run(handle: Long, server: String?, now: Long) = RustCaptureEngine.run(handle, server, now)
    override fun outside(handle: Long, server: String?, servers: Array<String>, now: Long, periodId: String) =
        RustCaptureEngine.outside(handle, server, servers, now, periodId)
    override fun effect(index: Int) = RustCaptureEngine.effect(index)
    override fun stoppedAt(index: Int) = RustCaptureEngine.stoppedAt(index)
    override fun outsideLoad(ids: Array<String>) = RustCaptureEngine.outsideLoad(ids)
    override fun restore(index: Int, summaryTime: Long, current: Boolean) =
        RustCaptureEngine.restore(index, summaryTime, current)
    override fun outsideSetRunning(value: Boolean, now: Long) = RustCaptureEngine.outsideSetRunning(value, now)
    override fun outsideScriptStart(battle: Boolean, server: String, servers: Array<String>, now: Long) =
        RustCaptureEngine.outsideScriptStart(battle, server, servers, now)
    override fun outsideScriptEnd() = RustCaptureEngine.outsideScriptEnd()
    override fun outsideServiceStop(now: Long) = RustCaptureEngine.outsideServiceStop(now)
    override fun outsideDelete(id: String) = RustCaptureEngine.outsideDelete(id)
    override fun outsideClear() = RustCaptureEngine.outsideClear()
    override fun outsideDeleteEntry(entryId: String) = RustCaptureEngine.outsideDeleteEntry(entryId)
    override fun outsidePublish() = RustCaptureEngine.outsidePublish()
    override fun outsideAccounts() = RustCaptureEngine.outsideAccounts()
    override fun runSetRunning(
        value: Boolean,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ) = RustCaptureEngine.runSetRunning(value, ids, current, serverCurrent)
    override fun runStart(
        vpnRunning: Boolean,
        server: String,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ) = RustCaptureEngine.runStart(vpnRunning, server, ids, current, serverCurrent)
    override fun runStopCollection(ids: Array<String>, current: Array<String>, serverCurrent: Array<String>) =
        RustCaptureEngine.runStopCollection(ids, current, serverCurrent)
    override fun runFinish(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
    ) = RustCaptureEngine.runFinish(ids, current, serverCurrent, hasTimes, timesRan)
    override fun runFinishPart(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
        part: Int,
    ) = RustCaptureEngine.runFinishPart(ids, current, serverCurrent, hasTimes, timesRan, part)
    override fun runDiscard() = RustCaptureEngine.runDiscard()
    override fun adoptFolder(name: String, now: Long) = RustCaptureEngine.adoptFolder(name, now)
    override fun load() = RustCaptureEngine.load()
    override fun loadFolder(name: String) = RustCaptureEngine.loadFolder(name)
    override fun writeDiagnostic(handle: Long) = RustCaptureEngine.writeDiagnostic(handle)
    override fun prefetch(id: String) = RustCaptureEngine.prefetch(id)
    override fun saveState(id: String) = RustCaptureEngine.saveState(id)
    override fun retain(keep: Array<String>) = RustCaptureEngine.retain(keep)
    override fun dropAccount(id: String) = RustCaptureEngine.dropAccount(id)
    override fun clearAccounts() = RustCaptureEngine.clearAccounts()
    override fun readSummary(id: String, generation: Long) = RustCaptureEngine.readSummary(id, generation)
    override fun readState(id: String, known: Long, disk: Boolean) = RustCaptureEngine.readState(id, known, disk)
    override fun readEventState(id: String, known: Long, disk: Boolean, query: Int) =
        RustCaptureEngine.readEventState(id, known, disk, query)
    override fun status() = RustCaptureEngine.status()
}
