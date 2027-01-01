package com.scrollix.app.di

import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.scrollix.app.diagnostics.AccessibilityEventDebugLogger
import com.scrollix.core.model.ScrollDirection
import com.scrollix.core.model.ScrollSample
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccessibilityEventDebugLoggerImpl @Inject constructor() : AccessibilityEventDebugLogger {

    private data class CapturedKey(
        val pkg: String,
        val elapsedMs: Long,
        val dx: Int,
        val dy: Int,
    )

    private data class CapturedMeta(
        val seq: Long,
        val viewId: String?,
        val className: String?,
        val fromIndex: Int,
        val toIndex: Int,
        val itemCount: Int,
        val scrollY: Int,
        val maxScrollY: Int,
        val eventTime: Long,
    )

    private val seqCounter = AtomicLong(0L)
    private val pendingLock = Any()
    private val pendingMeta = LinkedHashMap<CapturedKey, ArrayDeque<CapturedMeta>>()

    override fun logNonScrollEvent(event: AccessibilityEvent, elapsedMs: Long, note: String) {
        val seq = seqCounter.incrementAndGet()
        val pkg = event.packageName?.toString()
        val type = AccessibilityEvent.eventTypeToString(event.eventType)
        val viewId = safeViewId(event)
        val fromIndex = event.fromIndex
        val toIndex = event.toIndex
        val itemCount = event.itemCount
        val cls = runCatching { event.className?.toString() }.getOrNull()
        Log.i(
            TAG,
            "ev=$seq pkg=$pkg type=$type viewId=${viewId ?: "null"} cls=${cls ?: "null"} fromIndex=$fromIndex toIndex=$toIndex itemCount=$itemCount time=${event.eventTime} elapsed=$elapsedMs counted=false reason=$note",
        )
    }

    override fun logDroppedScrollEvent(event: AccessibilityEvent, elapsedMs: Long, reason: String) {
        val seq = seqCounter.incrementAndGet()
        val pkg = event.packageName?.toString()
        val type = AccessibilityEvent.eventTypeToString(event.eventType)
        val viewId = safeViewId(event)
        val cls = runCatching { event.className?.toString() }.getOrNull()
        Log.i(
            TAG,
            "ev=$seq pkg=$pkg type=$type viewId=${viewId ?: "null"} cls=${cls ?: "null"} fromIndex=${event.fromIndex} toIndex=${event.toIndex} itemCount=${event.itemCount} dx=${event.scrollDeltaX} dy=${event.scrollDeltaY} scrollY=${event.scrollY} maxScrollY=${event.maxScrollY} time=${event.eventTime} elapsed=$elapsedMs counted=false reason=$reason",
        )
    }

    override fun captureIncomingScrollEvent(event: AccessibilityEvent, sample: ScrollSample) {
        val seq = seqCounter.incrementAndGet()
        val meta = CapturedMeta(
            seq = seq,
            viewId = safeViewId(event),
            className = runCatching { event.className?.toString() }.getOrNull(),
            fromIndex = event.fromIndex,
            toIndex = event.toIndex,
            itemCount = event.itemCount,
            scrollY = event.scrollY,
            maxScrollY = event.maxScrollY,
            eventTime = event.eventTime,
        )
        val key = CapturedKey(sample.packageName, sample.elapsedMs, sample.dx, sample.dy)
        synchronized(pendingLock) {
            while (pendingMeta.size >= MAX_PENDING_KEYS) {
                val oldestKey = pendingMeta.keys.firstOrNull() ?: break
                pendingMeta.remove(oldestKey)
            }
            val queue = pendingMeta.getOrPut(key) { ArrayDeque() }
            queue.addLast(meta)
        }
    }

    override fun logScrollDecision(
        sample: ScrollSample,
        shortForm: Boolean,
        direction: ScrollDirection?,
        counted: Boolean,
        reason: String,
        total: Int?,
    ) {
        val key = CapturedKey(sample.packageName, sample.elapsedMs, sample.dx, sample.dy)
        val meta = synchronized(pendingLock) {
            val q = pendingMeta[key]
            val popped = q?.removeFirstOrNull()
            if (q != null && q.isEmpty()) pendingMeta.remove(key)
            popped
        }
        Log.i(
            TAG,
            "ev=${meta?.seq ?: -1} pkg=${sample.packageName} type=TYPE_VIEW_SCROLLED viewId=${meta?.viewId ?: "null"} cls=${meta?.className ?: "null"} fromIndex=${meta?.fromIndex ?: -1} toIndex=${meta?.toIndex ?: -1} itemCount=${meta?.itemCount ?: -1} dx=${sample.dx} dy=${sample.dy} scrollY=${meta?.scrollY ?: -1} maxScrollY=${meta?.maxScrollY ?: -1} dir=${direction ?: "NONE"} shortForm=$shortForm time=${meta?.eventTime ?: -1} elapsed=${sample.elapsedMs} counted=$counted reason=$reason total=${total ?: -1}",
        )
    }

    private fun safeViewId(event: AccessibilityEvent): String? = runCatching {
        val src = event.source ?: return@runCatching null
        try {
            src.viewIdResourceName
        } finally {
            @Suppress("DEPRECATION")
            runCatching { src.recycle() }
        }
    }.getOrNull()

    companion object {
        private const val TAG = "ScrollixA11yDbg"
        private const val MAX_PENDING_KEYS = 128
    }
}
