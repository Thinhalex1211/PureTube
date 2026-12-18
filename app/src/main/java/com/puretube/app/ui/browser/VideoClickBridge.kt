package com.puretube.app.ui.browser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import com.puretube.app.data.extractor.StreamRepository
import org.json.JSONObject

/**
 * `@JavascriptInterface` bridge receiving SPA video clicks from `m.youtube.com`
 * and forwarding extracted `videoId` values safely onto the Main Thread.
 */
class VideoClickBridge(
    private val onVideoSelected: (videoId: String, watchUrl: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var bypassVideoId: String? = null

    @Volatile
    var bypassAll: Boolean = false

    private var lastDispatchedId: String? = null
    private var lastDispatchedAtMs: Long = 0L

    /**
     * Called from WebView's JavaBridge background thread when a video link or SPA navigation occurs.
     */
    @JavascriptInterface
    fun onVideoSelected(rawUrlOrId: String?) {
        if (bypassAll || rawUrlOrId.isNullOrBlank()) return
        val videoId = StreamRepository.extractVideoId(rawUrlOrId) ?: return

        // Do not hijack playback when the user explicitly activated WebView Fallback for this video
        if (videoId == bypassVideoId) return

        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (videoId == lastDispatchedId && (now - lastDispatchedAtMs) < DEDUP_WINDOW_MS) {
                return
            }
            lastDispatchedId = videoId
            lastDispatchedAtMs = now
        }

        val canonicalWatchUrl = "https://m.youtube.com/watch?v=$videoId"
        mainHandler.post {
            if (!bypassAll && videoId != bypassVideoId) {
                onVideoSelected.invoke(videoId, canonicalWatchUrl)
            }
        }
    }

    companion object {
        const val BRIDGE_NAME = "PureTubeBridge"
        private const val DEDUP_WINDOW_MS = 600L

        /**
         * Builds the idempotent JavaScript SPA click & history interceptor + fallback video guard.
         */
        fun buildInterceptorScript(
            bypassVideoId: String?,
            bypassAll: Boolean = false
        ): String {
            val quotedBypass = if (bypassVideoId.isNullOrBlank()) {
                "null"
            } else {
                JSONObject.quote(bypassVideoId)
            }
            val bypassAllLiteral = if (bypassAll) "true" else "false"

            return """
                (function() {
                    window.__puretubeBypassVideoId = $quotedBypass;
                    window.__puretubeBypassAll = $bypassAllLiteral;

                    function extractVideoId(rawUrl) {
                        if (!rawUrl) return null;
                        try {
                            var url = new URL(rawUrl, window.location.origin);
                            var host = (url.hostname || '').toLowerCase();
                            if (host === 'youtu.be') {
                                var shortSeg = url.pathname.split('/').filter(Boolean)[0];
                                return shortSeg || null;
                            }
                            if (host.indexOf('youtube.com') !== -1) {
                                var v = url.searchParams.get('v');
                                if (v) return v;
                                var parts = url.pathname.split('/').filter(Boolean);
                                if (parts.length >= 2 && (parts[0] === 'shorts' || parts[0] === 'live' || parts[0] === 'embed')) {
                                    return parts[1];
                                }
                            }
                        } catch (e) {}
                        return null;
                    }

                    function pauseAllVideos() {
                        var videos = document.querySelectorAll('video');
                        for (var i = 0; i < videos.length; i++) {
                            try {
                                videos[i].pause();
                            } catch (e) {}
                        }
                    }

                    function shouldInterceptVideo(videoId) {
                        if (!videoId || window.__puretubeBypassAll) return false;
                        return videoId !== window.__puretubeBypassVideoId;
                    }

                    if (!window.__puretubeSpaHooked) {
                        window.__puretubeSpaHooked = true;

                        document.addEventListener('click', function(event) {
                            var target = event.target;
                            if (!target || !target.closest) return;
                            var anchor = target.closest('a[href]');
                            if (!anchor) return;
                            var href = anchor.getAttribute('href') || anchor.href;
                            var videoId = extractVideoId(href);
                            if (!shouldInterceptVideo(videoId)) return;

                            event.preventDefault();
                            event.stopPropagation();
                            if (event.stopImmediatePropagation) {
                                event.stopImmediatePropagation();
                            }
                            pauseAllVideos();
                            if (window.PureTubeBridge && window.PureTubeBridge.onVideoSelected) {
                                window.PureTubeBridge.onVideoSelected(anchor.href || href);
                            }
                        }, true);

                        var origPushState = history.pushState;
                        history.pushState = function(state, title, url) {
                            var res = origPushState.apply(history, arguments);
                            if (url) {
                                var nextId = extractVideoId(String(url));
                                if (shouldInterceptVideo(nextId)) {
                                    pauseAllVideos();
                                    if (window.PureTubeBridge && window.PureTubeBridge.onVideoSelected) {
                                        window.PureTubeBridge.onVideoSelected(String(url));
                                    }
                                }
                            }
                            return res;
                        };

                        document.addEventListener('play', function(event) {
                            var el = event.target;
                            if (!el || el.tagName !== 'VIDEO') return;
                            var currentId = extractVideoId(window.location.href);
                            if (currentId && shouldInterceptVideo(currentId)) {
                                try { el.pause(); } catch (e) {}
                            }
                        }, true);
                    }
                })();
            """.trimIndent()
        }
    }
}
