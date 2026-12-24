package com.jcapps.adbserver

import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Rebuild addition: one server for any number of phones.
 *
 * Every app installation has its own token and starts the server over its own adb shell. The
 * original started one process per phone, so only the first one got the port and every other phone
 * was answered "Invalid token."; the server also died with the adb session that had started it.
 *
 * Now a phone *joins* (`ADBServer <encryptedToken> --join <pid of its adb shell>`): it adds its token
 * and a lease to [DIR] and starts the detached server (`ADBServer --daemon`) only when none runs.
 * The server accepts every token in [DIR] and exits once no lease has been alive for [IDLE_EXIT_MS].
 * Only processes with adb shell access can write to [DIR], the same right needed to start a server.
 */
internal object SharedServer {

    // The app's launch script reads the first word (the pid) of INFO, see AdbBinary.startServer
    private val DIR = File("/data/local/tmp/.adbremote_server")
    private val INFO = File(DIR, "server") // "<pid> <start time> <version>" of the running server
    private val TOKENS = File(DIR, "tokens") // one token per line, newest last
    private val LEASES = File(DIR, "leases") // file name = pid, content = its start time
    private val LOCK = File(DIR, "lock")

    private const val MAX_TOKENS = 32
    private const val START_TIMEOUT_MS = 20_000L
    private const val LEASE_CHECK_MS = 10_000L
    private const val IDLE_EXIT_MS = 5 * 60_000L

    // ---------------------------------------------------------------- phone side (--join)

    /** Registers the phone and makes sure a server at least as new as this one runs; false = failed. */
    fun join(token: String, shellPid: Int): Boolean {
        prepareDir()
        return withLock {
            addToken(token)
            startTime(shellPid)?.let { File(LEASES, shellPid.toString()).writeText(it) }
            val info = runningServer()
            if (info != null && compareVersions(info.version, VERSION) >= 0) return@withLock true
            stopServers(info)
            startDaemon()
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (runningServer() != null) return@withLock true
                Thread.sleep(100)
            }
            false
        }
    }

    private fun addToken(token: String) {
        val tokens = readTokens().filter { it != token } + token
        val temp = File(DIR, "tokens.new")
        temp.writeText(tokens.takeLast(MAX_TOKENS).joinToString("\n", postfix = "\n"))
        temp.renameTo(TOKENS)
    }

    /** Own session, no inherited streams: the server must survive the adb session that starts it. */
    private fun startDaemon() {
        val main = ADBServer::class.java.name
        ProcessBuilder("sh", "-c", "(setsid app_process / $main --daemon >/dev/null 2>&1 </dev/null &)")
            .start().waitFor() // CLASSPATH is inherited
    }

    /**
     * Ends an older shared server and every server of an app version before this scheme: those hold
     * the port but know only one phone's token.
     */
    private fun stopServers(info: Info?) {
        INFO.delete() // a dying server may still accept connections: join() must wait for the new one
        val main = ADBServer::class.java.name
        val pids = File("/proc").list().orEmpty().mapNotNull { it.toIntOrNull() }.filter { pid ->
            val args = commandLine(pid)
            pid != android.os.Process.myPid() && main in args &&
                (pid == info?.pid || ("--join" !in args && "--daemon" !in args))
        }
        pids.forEach { Shell.run("kill $it", false) }
        val deadline = System.currentTimeMillis() + 3000
        while (pids.any { main in commandLine(it) }) {
            if (System.currentTimeMillis() > deadline) {
                pids.forEach { Shell.run("kill -9 $it", false) }
                break
            }
            Thread.sleep(50)
        }
    }

    // ---------------------------------------------------------------- server side (--daemon)

    /** Publishes this process as the running server (call once the port is bound). */
    fun announce() {
        prepareDir()
        val pid = android.os.Process.myPid()
        val temp = File(DIR, "server.new")
        temp.writeText("$pid ${startTime(pid)} $VERSION\n")
        temp.renameTo(INFO)
    }

    /** Blocks as long as phones are connected (plus [IDLE_EXIT_MS] for reconnects). */
    fun awaitIdle() {
        var lastUsed = System.currentTimeMillis()
        while (true) {
            Thread.sleep(LEASE_CHECK_MS)
            if (hasLeases()) lastUsed = System.currentTimeMillis()
            if (System.currentTimeMillis() - lastUsed < IDLE_EXIT_MS) continue
            // under the lock, so a phone joining right now does not rely on a server that is leaving
            val leave = withLock { !hasLeases().also { if (!it) INFO.delete() } }
            if (leave) return
        }
    }

    private fun hasLeases(): Boolean = LEASES.listFiles().orEmpty().count { lease ->
        val pid = lease.name.toIntOrNull()
        val alive = pid != null && startTime(pid) == runCatching { lease.readText() }.getOrNull()
        if (!alive) lease.delete()
        alive
    } > 0

    @Volatile private var known: Set<String> = emptySet()
    private var knownStamp = 0L to 0L

    /** Whether [token] belongs to a registered phone; re-reads the file when a phone was added. */
    fun isAllowed(token: String?): Boolean {
        if (token.isNullOrEmpty()) return false
        if (token in known) return true
        synchronized(this) {
            val stamp = TOKENS.lastModified() to TOKENS.length()
            if (stamp != knownStamp) {
                known = readTokens().toSet()
                knownStamp = stamp
            }
        }
        return token in known
    }

    // ---------------------------------------------------------------- helpers

    private class Info(val pid: Int, val version: String)

    /** The announced server if its process still runs and accepts connections. */
    private fun runningServer(): Info? {
        val parts = runCatching { INFO.readText().trim().split(' ') }.getOrNull() ?: return null
        val pid = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val version = parts.getOrNull(2) ?: return null
        if (startTime(pid) != parts[1]) return null
        val reachable = runCatching {
            Socket().use { it.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), ADBServer.PORT), 2000) }
        }.isSuccess
        return if (reachable) Info(pid, version) else null
    }

    private fun readTokens(): List<String> =
        runCatching { TOKENS.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())

    /** Start time of [pid] in clock ticks (tells a process from a later one with the same pid). */
    private fun startTime(pid: Int): String? = runCatching {
        // the command name (field 2) may contain spaces and brackets: count from its end
        File("/proc/$pid/stat").readText().substringAfterLast(')').trim().split(' ')[19]
    }.getOrNull()

    private fun commandLine(pid: Int): List<String> =
        runCatching { File("/proc/$pid/cmdline").readText().split('\u0000') }.getOrDefault(emptyList())

    private fun prepareDir() {
        LEASES.mkdirs()
        DIR.setReadable(false, false); DIR.setReadable(true, true)
        DIR.setExecutable(false, false); DIR.setExecutable(true, true)
        DIR.setWritable(false, false); DIR.setWritable(true, true)
    }

    private fun <T> withLock(block: () -> T): T =
        RandomAccessFile(LOCK, "rw").use { file -> file.channel.lock().use { block() } }

    /** "1.10.0" > "1.9.2". */
    private fun compareVersions(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    private const val VERSION = BuildConfig.VERSION_NAME
}
