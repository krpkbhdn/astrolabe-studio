package com.github.krpkbhdn.astrolabe.ui.web

import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val ASK_TIMEOUT_MILLIS = 2_000L

/** Blocking work on [this] (the IO dispatcher in production, injected so tests run it on their own scheduler). */
internal suspend fun <T> CoroutineContext.io(block: () -> T): T = withContext(this) { block() }

/** One page query with its own request id; null after the timeout. The page's reply is handed over by [WebAnnotations.onMarkReply]. */
internal suspend inline fun <reified T : InspectorMessage> askPage(view: WebView, script: (String) -> String): T? {
    val waiters = view.annotations.markWaiters
    val reqId = UUID.randomUUID().toString()
    val reply = CompletableDeferred<InspectorMessage>()
    waiters[reqId] = reply
    return try {
        view.host.runScript(script(reqId))
        withTimeoutOrNull(ASK_TIMEOUT_MILLIS) { reply.await() } as? T
    } finally {
        waiters.remove(reqId)
    }
}
