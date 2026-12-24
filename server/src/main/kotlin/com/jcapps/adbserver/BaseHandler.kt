package com.jcapps.adbserver

import com.koushikdutta.async.http.server.AsyncHttpServerRequest
import com.koushikdutta.async.http.server.AsyncHttpServerResponse
import com.koushikdutta.async.http.server.HttpServerRequestCallback
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/**
 * Base of every endpoint. Logs the request to stdout, checks the `token` header against
 * the registered phones ([SharedServer]) and only then dispatches to [handle].
 *
 * In the dex, R8 devirtualized AndroidAsync's `HttpServerRequestCallback.onRequest` into [onRequest]
 * (obf m144) and the router stores `AbstractC0106` directly.
 */
// obf: AbstractC0106 (f224 = param)
abstract class BaseHandler(val param: Param) : HttpServerRequestCallback {

    // obf: m144
    final override fun onRequest(request: AsyncHttpServerRequest, response: AsyncHttpServerResponse) {
        // Query lambda: obf C0191(1) (per entry) + C0025(key) (per value)
        val query = request.query.entries.joinToString("&") { entry ->
            val key = entry.key
            val values = checkNotNull(entry.value)
            values.joinToString("&") { "$key=$it" }
        }
        var path = request.path
        if (query.isNotEmpty()) {
            path = "$path?$query"
        }
        println("\n" + request.method + ": " + path + '\n')
        val token = request.headers.get("token")
        if (token == null || !SharedServer.isAllowed(token)) {
            response.sendError("Invalid token.")
        } else if (slow) {
            // Rebuild: off the server thread, so one phone's slow request does not hold up the
            // others; one worker per phone keeps the order of its own requests
            WORKERS.getOrPut(token) { Executors.newSingleThreadExecutor(DaemonThreads) }
                .execute { handleSafely(request, response) }
        } else {
            handleSafely(request, response)
        }
    }

    // Anything uncaught, on a worker or on AsyncServer's thread, would end the server for all phones.
    private fun handleSafely(request: AsyncHttpServerRequest, response: AsyncHttpServerResponse) {
        try {
            handle(request, response)
        } catch (e: Throwable) {
            println(e.stackTraceToString())
            response.sendError(e.toString())
        }
    }

    /**
     * Runs shell commands or other slow work: handled off the server thread. Not for handlers of
     * multipart bodies, which must set their callbacks on the server thread before the body arrives.
     */
    protected open val slow: Boolean get() = false

    // obf: mo143
    abstract fun handle(request: AsyncHttpServerRequest, response: AsyncHttpServerResponse)

    // obf: m145
    protected fun AsyncHttpServerResponse.sendError(message: String) {
        sendResponse(this, BaseResponse(null, false, message))
    }

    // obf: m146
    protected fun AsyncHttpServerResponse.sendSuccess(data: Any) {
        sendResponse(this, BaseResponse(data, true, null))
    }

    /** "Missing a query. Missing b query." */
    // obf: m147
    protected fun AsyncHttpServerResponse.sendMissingQueries(vararg queries: String) {
        sendError(queries.joinToString(" ") { "Missing $it query." })
    }

    /**
     * R8 inlined `Gson.toJson(Object, Type)` (StringWriter + `newJsonWriter`) and
     * `AsyncHttpServerResponse.send(String)` (Content-Type header, else "text/html; charset=utf-8",
     * then UTF-8 bytes) here; this is the source-level equivalent.
     */
    // obf: m148
    private fun sendResponse(response: AsyncHttpServerResponse, body: BaseResponse<*>) {
        response.headers.set("Content-Type", "application/json; charset=utf-8")
        response.send(param.gson.toJson(body, BaseResponse::class.java))
    }

    private companion object {
        val WORKERS = ConcurrentHashMap<String, ExecutorService>()
        val DaemonThreads = ThreadFactory { Thread(it, "phone-worker").apply { isDaemon = true } }
    }
}
