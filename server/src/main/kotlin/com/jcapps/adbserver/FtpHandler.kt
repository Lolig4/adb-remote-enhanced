package com.jcapps.adbserver

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.annotations.SerializedName
import com.guichaguri.minimalftp.FTPConnection
import com.guichaguri.minimalftp.FTPServer
import com.guichaguri.minimalftp.api.IFileSystem
import com.guichaguri.minimalftp.api.IUserAuthenticator
import com.guichaguri.minimalftp.impl.NativeFileSystem
import com.koushikdutta.async.AsyncNetworkSocket
import com.koushikdutta.async.http.body.AsyncHttpRequestBody
import com.koushikdutta.async.http.body.JSONObjectBody
import com.koushikdutta.async.http.server.AsyncHttpServerRequest
import com.koushikdutta.async.http.server.AsyncHttpServerResponse
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket

/**
 * POST /ftp/start (JSON body [FTPParams]) and POST /ftp/stop — runs a MinimalFTP server on the TV.
 *
 * In the dex this is one branch of the merged handler class C0171 (its constructor for EnumC0177).
 * MinimalFTP itself is R8-shrunk and inlined into the dex (C0317 = FTPServer, C0229 = FTPConnection
 * with ConnectionHandler/FileHandler inlined, C0053 = ServerThread); here the real library is used and
 * only the app's own glue/modifications are ported.
 */
// obf: C0171 (EnumC0177 branch of mo143)
class FtpHandler(param: Param, private val action: Action) : BaseHandler(param) { // obf: f355

    // obf: EnumC0177 (START = f371, STOP = f370)
    enum class Action {
        START, // POST /ftp/start
        STOP,  // POST /ftp/stop
    }

    override fun handle(request: AsyncHttpServerRequest, response: AsyncHttpServerResponse) {
        when (action) {
            Action.START -> start(request, response)
            Action.STOP -> {
                MiscUtils.ignoreExceptions { FtpServerManager.stop(phone(request)) } // obf: m354(C0191(2))
                response.sendSuccess("FTP server stopped.")
            }
        }
    }

    /** The calling phone (its token is checked and thus present). */
    private fun phone(request: AsyncHttpServerRequest): String = request.headers.get("token")

    private fun start(request: AsyncHttpServerRequest, response: AsyncHttpServerResponse) {
        val body = request.getBody<AsyncHttpRequestBody<*>>()
        if (body !is JSONObjectBody) {
            response.sendError("Body must be JSON.")
            return
        }
        val json = body.get()
        // A fresh Gson (obf: new C0344()), not param.gson.
        val params: FTPParams? = try {
            Gson().fromJson(json?.toString(), FTPParams::class.java)
        } catch (e: JsonSyntaxException) { // obf: C0036 — RECON-UNSURE: JsonSyntaxException vs JsonParseException
            null
        }
        if (params == null) {
            response.sendError("FTP server needs FTP params.")
            return
        }
        // Fixed (rebuild): a body without "ip_address" left the field null (Gson bypasses the
        // constructor) and crashed the request with an NPE.
        @Suppress("SENSELESS_COMPARISON")
        if (params.ipAddress == null || !MiscUtils.isValidIpAddress(params.ipAddress)) {
            response.sendError("Invalid IP address.")
            return
        }
        if (params.port !in 0..65535) { // obf: C0255 = IntRange(0, 65535)
            response.sendError("Invalid port.")
            return
        }
        try {
            val fallbackDir = File(params.fallbackDir ?: "/sdcard")
            val dir = MiscUtils.resolveDirectory(params.defaultDir) { fallbackDir }
            val rootDir = if (dir.canRead()) dir else fallbackDir
            val username = params.username?.takeUnless { it.isBlank() }
            FtpServerManager.start(
                phone(request),
                params.ipAddress,
                params.port,
                FtpAccount(
                    (request.socket as? AsyncNetworkSocket)?.remoteAddress?.address,
                    rootDir, params.readOnly, params.passiveModeEnabled, username, params.password,
                ),
            )
            response.sendSuccess("FTP server started.")
        } catch (e: Exception) {
            response.sendError(e.toString())
        }
    }
}

/** JSON body of POST /ftp/start (names as sent by the app). */
// obf: C0066 (toString "FTPParams(ipAddress=...")
data class FTPParams(
    @field:SerializedName("ip_address") val ipAddress: String,          // obf: f149 / m97
    @field:SerializedName("port") val port: Int,                         // obf: f148 / m98
    @field:SerializedName("default_dir") val defaultDir: String?,        // obf: f153 / m93
    @field:SerializedName("fallback_dir") val fallbackDir: String?,      // obf: f151 / m92
    @field:SerializedName("read_only") val readOnly: Boolean,            // obf: f155 / m96
    @field:SerializedName("passive_mode") val passiveModeEnabled: Boolean, // obf: f154 / m95
    @field:SerializedName("username") val username: String?,             // obf: f150 / m94
    @field:SerializedName("password") val password: String?,             // obf: f152 / m99
)

/** FTP settings of one phone; [address] = where the phone called from. */
internal data class FtpAccount(
    val address: InetAddress?,
    val root: File,
    val readOnly: Boolean,
    val passiveModeEnabled: Boolean,
    val username: String?, // null = anonymous
    val password: String?,
)

/**
 * The running FTP servers: one per port, shared by all phones that use this port, each with its own
 * [FtpAccount]. (Rebuild: the original held a single server, so a phone opening its file browser
 * cut off the transfers of every other phone.)
 */
internal object FtpServerManager {

    private class Running(val accounts: FtpAccounts, val server: FtpServer)

    // obf: AbstractC0353.f785 (the original: one server)
    private val servers = HashMap<Pair<String, Int>, Running>() // by address and port

    // obf: AbstractC0353.m362 (FTPServer.listen(InetAddress, int) inlined)
    @Synchronized
    @Throws(IOException::class)
    fun start(phone: String, ipAddress: String, port: Int, account: FtpAccount) {
        // unchanged settings: keep the phone's connections and transfers
        if (servers[ipAddress to port]?.accounts?.get(phone) == account) return
        MiscUtils.ignoreExceptions { stop(phone) } // obf: m354(C0191(2))
        val running = servers.getOrPut(ipAddress to port) {
            val accounts = FtpAccounts()
            val server = FtpServer(accounts)
            server.listen(InetAddress.getByName(ipAddress), port)
            Running(accounts, server)
        }
        running.accounts.put(phone, account)
    }

    /** Ends the FTP access of [phone]; a server without any account left is closed. */
    // obf: C0191 mode 2 (mo100)
    @Synchronized
    fun stop(phone: String) {
        val iterator = servers.values.iterator()
        while (iterator.hasNext()) {
            val running = iterator.next()
            running.accounts.remove(phone)
            if (running.accounts.isEmpty()) {
                iterator.remove()
                running.server.close()
            }
        }
    }
}

/**
 * MinimalFTP server with the app's extra "passive mode" switch (obf: C0317.f703). The app ships a
 * modified MinimalFTP that registers PASV, LPSV, EPSV and the "EPSV" feature only when it is on.
 * Stock MinimalFTP 1.0.6 has no such switch, so [FtpConnection] removes them after construction.
 */
// obf: C0317 (FTPServer; idleTimeout 300000, bufferSize 1024, explicitSecurity true = library defaults)
internal class FtpServer(private val accounts: FtpAccounts) : FTPServer(accounts) {

    override fun createConnection(socket: Socket): FTPConnection =
        FtpConnection(this, socket, idleTimeout, bufferSize, accounts.passiveModeFor(socket.inetAddress))
}

// obf: C0229 (FTPConnection; ConnectionHandler commands inlined)
internal class FtpConnection(
    server: FTPServer,
    socket: Socket,
    idleTimeout: Int,
    bufferSize: Int,
    passiveModeEnabled: Boolean,
) : FTPConnection(server, socket, idleTimeout, bufferSize) {

    val closed: Boolean get() = con.isClosed

    init {
        if (!passiveModeEnabled) {
            // RECON-UNSURE: emulation of the modified library. The original never registers these;
            // here they are removed right after the super constructor, which has already started the
            // connection thread and sent the greeting (theoretical race with a very fast client).
            commands.remove("PASV")
            commands.remove("LPSV")
            commands.remove("EPSV")
            features.remove("EPSV")
        }
    }
}

/**
 * Login for all phones that share a port. A connection is matched to an account by username and
 * password; between equal logins (and to decide on an anonymous greeting) the account set up from
 * the same address wins, then the newest. Without username it is "Ready!" right after connecting.
 */
// obf: C0086 (single user; fields f179 = fileSystem, f178 = username, f180 = password; inlined into C0229)
internal class FtpAccounts : IUserAuthenticator {

    private val accounts = LinkedHashMap<String, FtpAccount>() // by phone, newest last
    private val connections = HashMap<FTPConnection, String>()

    @Synchronized fun get(phone: String): FtpAccount? = accounts[phone]
    @Synchronized fun isEmpty(): Boolean = accounts.isEmpty()
    @Synchronized fun put(phone: String, account: FtpAccount) { accounts[phone] = account }

    /** Removes the account and closes its connections. */
    fun remove(phone: String) {
        val open = synchronized(this) {
            accounts.remove(phone)
            connections.filterValues { it == phone }.keys.toList().onEach { connections.remove(it) }
        }
        open.forEach { MiscUtils.ignoreExceptions { it.close() } }
    }

    private fun best(address: InetAddress?, matches: (FtpAccount) -> Boolean): Map.Entry<String, FtpAccount>? {
        val candidates = accounts.entries.filter { matches(it.value) }
        return candidates.lastOrNull { it.value.address != null && it.value.address == address } ?: candidates.lastOrNull()
    }

    @Synchronized
    fun passiveModeFor(address: InetAddress?): Boolean = best(address) { true }?.value?.passiveModeEnabled ?: true

    @Synchronized
    override fun needsUsername(con: FTPConnection): Boolean {
        val own = accounts.values.filter { it.address != null && it.address == con.address }
        return own.ifEmpty { accounts.values }.any { it.username != null }
    }

    // RECON-UNSURE: the inlined check tests the USER argument (`str != null`), so a password is
    // always requested after USER; reconstructed as such.
    override fun needsPassword(con: FTPConnection, username: String?, address: InetAddress?): Boolean =
        username != null

    // obf: m116
    @Synchronized
    override fun authenticate(
        con: FTPConnection,
        address: InetAddress?,
        username: String?,
        password: String?,
    ): IFileSystem<File> {
        val (phone, account) = best(con.address) { it.username == username && it.password == password }
            // named and anonymous accounts share the port: the login was asked for, but means no user
            ?: best(con.address) { it.username == null }.takeIf { username.equals("anonymous", ignoreCase = true) }
            ?: throw IUserAuthenticator.AuthException() // obf: C0281
        connections.keys.removeAll { (it as? FtpConnection)?.closed == true }
        connections[con] = phone
        return FtpFileSystem(account.root, account.readOnly)
    }
}

/**
 * NativeFileSystem plus a read-only mode and a recursive delete.
 * (The write checks for mkdirs/rename/chmod/touch were inlined into C0229 in the dex.)
 */
// obf: C0047 (f114 = root, f113 = readOnly, f115 = message)
internal class FtpFileSystem(root: File, private val readOnly: Boolean) : NativeFileSystem(root) {

    private val readOnlyMessage = "Permission denied. FTP server is configured for read-only access."

    // obf: m79
    private fun throwReadOnly(): Nothing = throw IOException(readOnlyMessage)

    // obf: m81
    override fun writeFile(file: File, start: Long): OutputStream {
        if (readOnly) throwReadOnly()
        return super.writeFile(file, start)
    }

    override fun mkdirs(file: File) {
        if (readOnly) throwReadOnly()
        super.mkdirs(file)
    }

    // obf: m78 — recursive, unlike the library
    override fun delete(file: File) {
        if (readOnly) throwReadOnly()
        if (file.isDirectory) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) {
                    delete(child)
                }
            }
        }
        if (file.delete()) {
            return
        }
        throw IOException("Couldn't delete file: " + file.absolutePath)
    }

    override fun rename(from: File, to: File) {
        if (readOnly) throwReadOnly()
        super.rename(from, to)
    }

    override fun chmod(file: File, perms: Int) {
        if (readOnly) throwReadOnly()
        super.chmod(file, perms)
    }

    override fun touch(file: File, time: Long) {
        if (readOnly) throwReadOnly()
        super.touch(file, time)
    }
}
