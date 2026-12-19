package com.puretube.app.ui.browser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import com.puretube.app.data.extractor.InitialVideoPreview
import com.puretube.app.data.extractor.StreamRepository
import org.json.JSONObject

/**
 * `@JavascriptInterface` bridge receiving SPA video clicks (with instant DOM preview metadata)
 * and dynamic bottom-bar height measurements from `m.youtube.com`.
 */
class VideoClickBridge(
    private val onVideoSelected: (InitialVideoPreview) -> Unit,
    private val onPlaylistSelected: (playlistId: String, playlistUrl: String) -> Unit = { _, _ -> },
    private val onBottomBarHeightChanged: (heightCssPx: Int) -> Unit = {},
    private val onWebScrollChanged: (atTop: Boolean, isScrolledDown: Boolean) -> Unit = { _, _ -> },
    private val onHorizontalTouchChanged: (Boolean) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var bypassVideoId: String? = null

    @Volatile
    var bypassAll: Boolean = false

    private var lastDispatchedId: String? = null
    private var lastDispatchedAtMs: Long = 0L
    private var lastDispatchedPlaylistId: String? = null
    private var lastDispatchedPlaylistAtMs: Long = 0L

    /**
     * Called from WebView's JavaBridge background thread when a video link or SPA navigation occurs.
     */
    @JavascriptInterface
    fun onVideoSelected(rawUrlOrId: String?) {
        onVideoSelectedWithMeta(rawUrlOrId, null, null, null)
    }

    /**
     * Called from WebView's JavaBridge background thread immediately when a video card is tapped
     * in the capture phase, delivering preview metadata so the player can render the thumbnail
     * and title on frame 0 without waiting for `StreamInfo.getInfo(...)`.
     */
    @JavascriptInterface
    fun onVideoSelectedWithMeta(
        rawUrlOrId: String?,
        title: String?,
        channelName: String?,
        thumbnailUrl: String?
    ) {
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

        val resolvedUrl = if (rawUrlOrId.startsWith("http://") || rawUrlOrId.startsWith("https://")) {
            rawUrlOrId
        } else {
            "https://m.youtube.com/watch?v=$videoId"
        }
        val cleanThumb = thumbnailUrl?.trim()
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val preview = InitialVideoPreview(
            videoId = videoId,
            watchUrl = resolvedUrl,
            title = title?.trim().orEmpty(),
            uploaderName = channelName?.trim().orEmpty(),
            thumbnailUrl = cleanThumb,
            clickedAtElapsedMs = now
        )
        mainHandler.post {
            if (!bypassAll && videoId != bypassVideoId) {
                onVideoSelected.invoke(preview)
            }
        }
    }

    /**
     * Called from WebView when the user clicks or navigates to a standalone YouTube playlist URL.
     */
    @JavascriptInterface
    fun onPlaylistSelected(rawUrl: String?) {
        if (bypassAll || rawUrl.isNullOrBlank()) return
        val playlistId = StreamRepository.extractPlaylistId(rawUrl) ?: return

        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (playlistId == lastDispatchedPlaylistId &&
                (now - lastDispatchedPlaylistAtMs) < DEDUP_WINDOW_MS
            ) {
                return
            }
            lastDispatchedPlaylistId = playlistId
            lastDispatchedPlaylistAtMs = now
        }

        val canonicalUrl = "https://www.youtube.com/playlist?list=$playlistId"
        mainHandler.post {
            if (!bypassAll) {
                onPlaylistSelected.invoke(playlistId, canonicalUrl)
            }
        }
    }

    /**
     * Receives the measured height in CSS pixels (= dp on mobile viewport) of YouTube's
     * visible bottom navigation bar (`ytm-pivot-bar-renderer` / `.pivot-bar-renderer`).
     */
    @JavascriptInterface
    fun onBottomBarHeightChanged(heightCssPx: Int) {
        val sanitized = heightCssPx.coerceIn(0, 120)
        mainHandler.post {
            onBottomBarHeightChanged.invoke(sanitized)
        }
    }

    /**
     * Reports whether the active web document/container is at the top (`<= 2px`) and whether the
     * user has scrolled down far enough (`> 150px`) for Back-to-Top behavior.
     */
    @JavascriptInterface
    fun onWebScrollChanged(atTop: Boolean, isScrolledDown: Boolean) {
        mainHandler.post {
            onWebScrollChanged.invoke(atTop, isScrolledDown)
        }
    }

    /**
     * Marks whether the current touch began inside a horizontal strip (chips, carousels, tabs)
     * so pull-to-refresh will not hijack horizontal drags.
     */
    @JavascriptInterface
    fun onHorizontalTouchChanged(active: Boolean) {
        mainHandler.post {
            onHorizontalTouchChanged.invoke(active)
        }
    }

    companion object {
        const val BRIDGE_NAME = "PureTubeBridge"
        private const val DEDUP_WINDOW_MS = 600L

        /**
         * Builds the idempotent JavaScript SPA click/history interceptor, fallback guard,
         * and bottom pivot-bar height observer (`ResizeObserver` + `MutationObserver`).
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

                    function cleanSingleLine(raw) {
                        if (!raw) return '';
                        return String(raw).replace(/\s+/g, ' ').trim();
                    }

                    function extractVideoMeta(anchor, videoId) {
                        var title = '';
                        var channelName = '';
                        var thumbnailUrl = '';
                        try {
                            var card = (anchor && anchor.closest)
                                ? (anchor.closest('ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-media-item, ytm-rich-item-renderer, ytm-playlist-video-renderer, ytm-reel-item-renderer, ytm-video-card-renderer, ytm-grid-video-renderer, ytm-shorts-lockup-view-model') || anchor)
                                : anchor;

                            if (card && card.querySelector) {
                                var titleEl = card.querySelector('h3, h4, .media-item-headline, .compact-media-item-headline, .video-card-title, #video-title');
                                if (titleEl) {
                                    title = cleanSingleLine(titleEl.textContent || titleEl.getAttribute('title') || titleEl.getAttribute('aria-label'));
                                }
                                if (!title && anchor) {
                                    title = cleanSingleLine(anchor.getAttribute('aria-label') || anchor.getAttribute('title'));
                                }

                                var bylineEl = card.querySelector('.YtmBadgeAndBylineRendererItemByline, ytm-badge-and-byline-renderer .small-text, .compact-media-item-byline, .subhead .small-text, .media-item-info .small-text');
                                if (bylineEl) {
                                    var rawChannel = cleanSingleLine(bylineEl.textContent);
                                    channelName = rawChannel.split(/\s*[•·]\s*/)[0].trim();
                                }

                                var imgEl = card.querySelector('img');
                                if (imgEl) {
                                    var src = imgEl.currentSrc || imgEl.getAttribute('src') || imgEl.getAttribute('data-thumb') || '';
                                    if (src && (src.indexOf('http://') === 0 || src.indexOf('https://') === 0)) {
                                        thumbnailUrl = src;
                                    }
                                    if (!title && imgEl.alt) {
                                        title = cleanSingleLine(imgEl.alt);
                                    }
                                }
                            }
                        } catch (e) {}
                        if (!thumbnailUrl && videoId) {
                            thumbnailUrl = 'https://i.ytimg.com/vi/' + videoId + '/hqdefault.jpg';
                        }
                        return {
                            title: title,
                            channelName: channelName,
                            thumbnailUrl: thumbnailUrl
                        };
                    }

                    function extractStandalonePlaylistId(rawUrl) {
                        if (!rawUrl || window.__puretubeBypassAll) return null;
                        try {
                            var url = new URL(rawUrl, window.location.origin);
                            var host = (url.hostname || '').toLowerCase();
                            if (host.indexOf('youtube.com') === -1) return null;
                            if (url.pathname.indexOf('/playlist') === 0) {
                                var listId = url.searchParams.get('list');
                                return listId ? listId : null;
                            }
                        } catch (e) {}
                        return null;
                    }

                    function measureBottomBar() {
                        var host = (window.location.hostname || '').toLowerCase();
                        var heightCssPx = 0;
                        if (host.indexOf('youtube.com') !== -1) {
                            var bar = document.querySelector('ytm-pivot-bar-renderer, .pivot-bar-renderer');
                            if (bar) {
                                try {
                                    var style = window.getComputedStyle(bar);
                                    var opacity = parseFloat(style.opacity || '1');
                                    var rect = bar.getBoundingClientRect();
                                    var isHidden = style.display === 'none' ||
                                        style.visibility === 'hidden' ||
                                        opacity <= 0.05 ||
                                        !!bar.closest('[hidden]');
                                    var onScreen = rect.width > 0 &&
                                        rect.height > 0 &&
                                        rect.bottom > 0 &&
                                        rect.top < window.innerHeight - 1;
                                    if (!isHidden && onScreen) {
                                        var h = Math.round(rect.height);
                                        if (h > 0 && h <= 120) {
                                            heightCssPx = h;
                                        }
                                    }
                                } catch (e) {}
                            }
                        }
                        if (window.__puretubeLastBottomBarH !== heightCssPx) {
                            window.__puretubeLastBottomBarH = heightCssPx;
                            if (window.PureTubeBridge && window.PureTubeBridge.onBottomBarHeightChanged) {
                                window.PureTubeBridge.onBottomBarHeightChanged(heightCssPx);
                            }
                        }
                        return bar || null;
                    }

                    function getMaxVisibleScrollTop() {
                        var maxTop = Math.max(
                            window.scrollY || window.pageYOffset || 0,
                            (document.scrollingElement && document.scrollingElement.scrollTop) || 0,
                            (document.documentElement && document.documentElement.scrollTop) || 0,
                            (document.body && document.body.scrollTop) || 0
                        );
                        var lastTarget = window.__puretubeLastScrollTarget;
                        if (lastTarget && lastTarget.isConnected && !lastTarget.closest('[hidden]')) {
                            var targetTop = lastTarget.scrollTop || 0;
                            if (targetTop > maxTop) {
                                maxTop = targetTop;
                            }
                        }
                        var containers = document.querySelectorAll('ytm-app, ytm-browse, ytm-search, [role="main"]');
                        for (var i = 0; i < containers.length; i++) {
                            var el = containers[i];
                            if (!el || el.clientHeight <= 0 || el.closest('[hidden]')) continue;
                            if ((el.scrollTop || 0) > maxTop) {
                                maxTop = el.scrollTop || 0;
                            }
                        }
                        return maxTop;
                    }

                    function emitScrollStateNow() {
                        var top = getMaxVisibleScrollTop();
                        var atTop = top <= 2;
                        var isScrolledDown = top > 150;
                        if (window.__puretubeLastAtTop !== atTop || window.__puretubeLastScrolledDown !== isScrolledDown) {
                            window.__puretubeLastAtTop = atTop;
                            window.__puretubeLastScrolledDown = isScrolledDown;
                            if (window.PureTubeBridge && window.PureTubeBridge.onWebScrollChanged) {
                                window.PureTubeBridge.onWebScrollChanged(atTop, isScrolledDown);
                            }
                        }
                    }

                    function scheduleScrollMeasure() {
                        var now = Date.now();
                        var lastRun = window.__puretubeLastScrollMeasureAt || 0;
                        if (now - lastRun >= 80) {
                            window.__puretubeLastScrollMeasureAt = now;
                            emitScrollStateNow();
                        }
                        if (window.__puretubeScrollTrailingTimer) {
                            clearTimeout(window.__puretubeScrollTrailingTimer);
                        }
                        window.__puretubeScrollTrailingTimer = setTimeout(function() {
                            window.__puretubeLastScrollMeasureAt = Date.now();
                            emitScrollStateNow();
                        }, 90);
                    }

                    function isHorizontalScrollOrigin(startEl) {
                        if (!startEl || !startEl.closest) return false;
                        if (startEl.closest('ytm-feed-filter-chip-bar-renderer, ytm-chip-cloud-renderer, .chip-bar, [role="tablist"], iron-selector, ytm-reel-shelf-renderer')) {
                            return true;
                        }
                        var node = startEl;
                        var depth = 0;
                        while (node && node !== document.body && node !== document.documentElement && depth < 6) {
                            if (node.scrollWidth > node.clientWidth + 8) {
                                try {
                                    var ox = window.getComputedStyle(node).overflowX;
                                    if (ox === 'auto' || ox === 'scroll') {
                                        return true;
                                    }
                                } catch (e) {}
                            }
                            node = node.parentElement;
                            depth++;
                        }
                        return false;
                    }

                    function bindBottomBarObservers(barEl) {
                        if (!barEl) return;
                        if (typeof ResizeObserver !== 'undefined') {
                            try {
                                if (!window.__puretubeBarResizeObserver) {
                                    window.__puretubeBarResizeObserver = new ResizeObserver(function() {
                                        measureBottomBar();
                                    });
                                }
                                if (window.__puretubeObservedBarEl !== barEl) {
                                    if (window.__puretubeObservedBarEl) {
                                        window.__puretubeBarResizeObserver.unobserve(window.__puretubeObservedBarEl);
                                    }
                                    window.__puretubeObservedBarEl = barEl;
                                    window.__puretubeBarResizeObserver.observe(barEl);
                                }
                            } catch (e) {}
                        }
                        if (!barEl.__puretubeAttrObserved && typeof MutationObserver !== 'undefined') {
                            barEl.__puretubeAttrObserved = true;
                            try {
                                var attrObs = new MutationObserver(function() {
                                    measureBottomBar();
                                });
                                attrObs.observe(barEl, { attributes: true, attributeFilter: ['style', 'class', 'hidden'] });
                            } catch (e) {}
                        }
                    }

                    if (!window.__puretubeSpaHooked) {
                        window.__puretubeSpaHooked = true;

                        document.addEventListener('click', function(event) {
                            var target = event.target;
                            if (!target || !target.closest) return;
                            var anchor = target.closest('a[href]');
                            if (!anchor) return;
                            var href = anchor.getAttribute('href') || anchor.href;
                            var fullHref = anchor.href || href;

                            var playlistId = extractStandalonePlaylistId(fullHref);
                            if (playlistId) {
                                event.preventDefault();
                                event.stopPropagation();
                                if (event.stopImmediatePropagation) {
                                    event.stopImmediatePropagation();
                                }
                                pauseAllVideos();
                                if (window.PureTubeBridge && window.PureTubeBridge.onPlaylistSelected) {
                                    window.PureTubeBridge.onPlaylistSelected(fullHref);
                                }
                                return;
                            }

                            var videoId = extractVideoId(fullHref);
                            if (!shouldInterceptVideo(videoId)) return;

                            event.preventDefault();
                            event.stopPropagation();
                            if (event.stopImmediatePropagation) {
                                event.stopImmediatePropagation();
                            }
                            pauseAllVideos();
                            if (window.PureTubeBridge) {
                                if (window.PureTubeBridge.onVideoSelectedWithMeta) {
                                    var meta = extractVideoMeta(anchor, videoId);
                                    window.PureTubeBridge.onVideoSelectedWithMeta(
                                        fullHref,
                                        meta.title,
                                        meta.channelName,
                                        meta.thumbnailUrl
                                    );
                                } else if (window.PureTubeBridge.onVideoSelected) {
                                    window.PureTubeBridge.onVideoSelected(fullHref);
                                }
                            }
                        }, true);

                        var origPushState = history.pushState;
                        history.pushState = function(state, title, url) {
                            var res = origPushState.apply(history, arguments);
                            if (url) {
                                var urlStr = String(url);
                                var nextPlaylistId = extractStandalonePlaylistId(urlStr);
                                if (nextPlaylistId) {
                                    pauseAllVideos();
                                    if (window.PureTubeBridge && window.PureTubeBridge.onPlaylistSelected) {
                                        window.PureTubeBridge.onPlaylistSelected(urlStr);
                                    }
                                } else {
                                    var nextId = extractVideoId(urlStr);
                                    if (shouldInterceptVideo(nextId)) {
                                        pauseAllVideos();
                                        if (window.PureTubeBridge && window.PureTubeBridge.onVideoSelected) {
                                            window.PureTubeBridge.onVideoSelected(urlStr);
                                        }
                                    }
                                }
                            }
                            setTimeout(function() {
                                bindBottomBarObservers(measureBottomBar());
                                emitScrollStateNow();
                            }, 60);
                            return res;
                        };

                        var origReplaceState = history.replaceState;
                        history.replaceState = function() {
                            var res = origReplaceState.apply(history, arguments);
                            setTimeout(function() {
                                bindBottomBarObservers(measureBottomBar());
                                emitScrollStateNow();
                            }, 60);
                            return res;
                        };

                        window.addEventListener('popstate', function() {
                            setTimeout(function() {
                                bindBottomBarObservers(measureBottomBar());
                                emitScrollStateNow();
                            }, 60);
                        });
                        window.addEventListener('resize', function() {
                            measureBottomBar();
                            emitScrollStateNow();
                        });

                        document.addEventListener('scroll', function(event) {
                            var target = event && event.target;
                            if (target && target !== document && target !== window && typeof target.scrollTop === 'number') {
                                window.__puretubeLastScrollTarget = target;
                            }
                            scheduleScrollMeasure();
                        }, { capture: true, passive: true });

                        document.addEventListener('touchstart', function(event) {
                            var active = isHorizontalScrollOrigin(event.target);
                            window.__puretubeHorizontalTouch = active;
                            if (active && window.PureTubeBridge && window.PureTubeBridge.onHorizontalTouchChanged) {
                                window.PureTubeBridge.onHorizontalTouchChanged(true);
                            }
                        }, { capture: true, passive: true });

                        function clearHorizontalTouch(event) {
                            if (event && event.touches && event.touches.length > 0) return;
                            if (window.__puretubeHorizontalTouch) {
                                window.__puretubeHorizontalTouch = false;
                                if (window.PureTubeBridge && window.PureTubeBridge.onHorizontalTouchChanged) {
                                    window.PureTubeBridge.onHorizontalTouchChanged(false);
                                }
                            }
                        }
                        document.addEventListener('touchend', clearHorizontalTouch, { capture: true, passive: true });
                        document.addEventListener('touchcancel', clearHorizontalTouch, { capture: true, passive: true });

                        if (typeof MutationObserver !== 'undefined' && document.documentElement) {
                            var domBarObs = new MutationObserver(function() {
                                bindBottomBarObservers(measureBottomBar());
                            });
                            domBarObs.observe(document.documentElement, { childList: true, subtree: true });
                        }

                        document.addEventListener('play', function(event) {
                            var el = event.target;
                            if (!el || el.tagName !== 'VIDEO') return;
                            var currentId = extractVideoId(window.location.href);
                            if (currentId && shouldInterceptVideo(currentId)) {
                                try { el.pause(); } catch (e) {}
                            }
                        }, true);
                    }

                    bindBottomBarObservers(measureBottomBar());
                    emitScrollStateNow();
                })();
            """.trimIndent()
        }
    }
}
