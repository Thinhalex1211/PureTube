package com.puretube.app.data.adblock

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Persistent preferences for PureTube browser filtering and UI options.
 */
class PureTubePreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _hideShorts = MutableStateFlow(prefs.getBoolean(KEY_HIDE_SHORTS, false))
    val hideShorts: StateFlow<Boolean> = _hideShorts.asStateFlow()

    private val _defaultWebViewPlayback =
        MutableStateFlow(prefs.getBoolean(KEY_DEFAULT_WEBVIEW_PLAYBACK, false))
    val defaultWebViewPlayback: StateFlow<Boolean> = _defaultWebViewPlayback.asStateFlow()

    private val _autoplayEnabled =
        MutableStateFlow(prefs.getBoolean(KEY_AUTOPLAY_ENABLED, true))
    val autoplayEnabled: StateFlow<Boolean> = _autoplayEnabled.asStateFlow()

    private val _useAuthForIpBlock =
        MutableStateFlow(prefs.getBoolean(KEY_USE_AUTH_FOR_IP_BLOCK, true))
    val useAuthForIpBlock: StateFlow<Boolean> = _useAuthForIpBlock.asStateFlow()

    private val _autoWebViewOnIpBlock =
        MutableStateFlow(prefs.getBoolean(KEY_AUTO_WEBVIEW_ON_IP_BLOCK, true))
    val autoWebViewOnIpBlock: StateFlow<Boolean> = _autoWebViewOnIpBlock.asStateFlow()

    private val _saveWatchHistory =
        MutableStateFlow(prefs.getBoolean(KEY_SAVE_WATCH_HISTORY, true))
    val saveWatchHistory: StateFlow<Boolean> = _saveWatchHistory.asStateFlow()

    fun setHideShorts(enabled: Boolean) {
        if (_hideShorts.value == enabled) return
        prefs.edit().putBoolean(KEY_HIDE_SHORTS, enabled).apply()
        _hideShorts.value = enabled
    }

    fun setDefaultWebViewPlayback(enabled: Boolean) {
        if (_defaultWebViewPlayback.value == enabled) return
        prefs.edit().putBoolean(KEY_DEFAULT_WEBVIEW_PLAYBACK, enabled).apply()
        _defaultWebViewPlayback.value = enabled
    }

    fun setAutoplayEnabled(enabled: Boolean) {
        if (_autoplayEnabled.value == enabled) return
        prefs.edit().putBoolean(KEY_AUTOPLAY_ENABLED, enabled).apply()
        _autoplayEnabled.value = enabled
    }

    fun setUseAuthForIpBlock(enabled: Boolean) {
        if (_useAuthForIpBlock.value == enabled) return
        prefs.edit().putBoolean(KEY_USE_AUTH_FOR_IP_BLOCK, enabled).apply()
        _useAuthForIpBlock.value = enabled
    }

    fun setAutoWebViewOnIpBlock(enabled: Boolean) {
        if (_autoWebViewOnIpBlock.value == enabled) return
        prefs.edit().putBoolean(KEY_AUTO_WEBVIEW_ON_IP_BLOCK, enabled).apply()
        _autoWebViewOnIpBlock.value = enabled
    }

    fun setSaveWatchHistory(enabled: Boolean) {
        if (_saveWatchHistory.value == enabled) return
        prefs.edit().putBoolean(KEY_SAVE_WATCH_HISTORY, enabled).apply()
        _saveWatchHistory.value = enabled
    }

    companion object {
        private const val PREFS_NAME = "puretube_prefs"
        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_DEFAULT_WEBVIEW_PLAYBACK = "default_webview_playback"
        private const val KEY_AUTOPLAY_ENABLED = "autoplay_enabled"
        private const val KEY_USE_AUTH_FOR_IP_BLOCK = "use_auth_for_ip_block"
        private const val KEY_AUTO_WEBVIEW_ON_IP_BLOCK = "auto_webview_on_ip_block"
        private const val KEY_SAVE_WATCH_HISTORY = "save_watch_history"
    }
}

/**
 * Builds cosmetic CSS & DOM-cleaning JavaScript to hide YouTube mobile ads,
 * "Open in YouTube App" upsell dialogs, and optionally Shorts tabs/shelves.
 */
object CosmeticCss {

    private const val BASE_AD_AND_UPSELL_CSS = """
        ytm-promoted-sparkles-web-renderer,
        ytm-promoted-video-renderer,
        ytm-compact-promoted-video-renderer,
        ytm-ad-slot-renderer,
        ytm-companion-slot-renderer,
        ytm-statement-banner-renderer,
        ytm-banner-promo-renderer,
        ytm-mealbar-promo-renderer,
        ytm-primetime-promo-renderer,
        ytm-upsell-dialog-renderer,
        #masthead-ad,
        .ad-container,
        .ad-showing .video-ads,
        .ytp-ad-module,
        .ytp-ad-overlay-container,
        .ytp-ad-player-overlay,
        .open-in-app-button,
        ytm-mobile-topbar-renderer a[href*="applink"],
        a[href^="vnd.youtube"],
        tp-yt-paper-dialog:has(ytm-upsell-dialog-renderer) {
            display: none !important;
        }
    """

    private const val SHORTS_HIDING_CSS = """
        ytm-reel-shelf-renderer,
        ytm-shorts-lockup-view-model,
        ytm-pivot-bar-item-renderer:has(> .pivot-shorts),
        ytm-pivot-bar-item-renderer[tab-identifier="FEshorts"],
        ytm-rich-section-renderer:has(ytm-reel-shelf-renderer),
        ytm-rich-section-renderer:has(ytm-shorts-lockup-view-model),
        ytm-rich-item-renderer:has(a[href^="/shorts/"]),
        ytm-video-with-context-renderer:has(a[href^="/shorts/"]),
        ytm-compact-video-renderer:has(a[href^="/shorts/"]) {
            display: none !important;
        }
    """

    private const val YOUTUBE_TOPBAR_REMOVAL_CSS = """
        :root,
        body,
        ytm-app {
            --ytm-mobile-topbar-height: 0px !important;
        }
        ytm-mobile-topbar-renderer,
        header.mobile-topbar-header,
        .mobile-topbar-header-content,
        .mobile-topbar-header {
            display: none !important;
            height: 0 !important;
            min-height: 0 !important;
            max-height: 0 !important;
            visibility: hidden !important;
            pointer-events: none !important;
            overflow: hidden !important;
        }
        #app,
        .page-container,
        ytm-app,
        ytm-app[has-mobile-topbar],
        ytm-browse,
        ytm-search,
        #header-bar,
        ytm-header-bar,
        .sticky-player,
        #player-container-id {
            padding-top: 0 !important;
            margin-top: 0 !important;
        }
        ytm-feed-filter-chip-bar-renderer,
        .chip-bar-contents,
        ytm-feed-filter-chip-bar-renderer .chip-bar-wrapper {
            top: 0 !important;
            margin-top: 0 !important;
        }
    """

    private const val MINI_PLAYER_SCROLL_PADDING_CSS = """
        ytm-browse,
        ytm-search,
        ytm-single-column-watch-next-results-renderer {
            padding-bottom: 68px !important;
        }
        ytm-pivot-bar-renderer,
        .pivot-bar-renderer {
            padding-bottom: 0 !important;
            margin-bottom: 0 !important;
        }
    """

    /**
     * Generates an idempotent JavaScript snippet that updates PureTube's cosmetic `<style>`
     * element, synchronizes Shorts visibility, and toggles bottom scroll padding when
     * the native MiniPlayer overlays the scrollable feed above `ytm-pivot-bar-renderer`.
     */
    fun buildInjectionScript(
        hideShorts: Boolean,
        miniPlayerPadding: Boolean = false
    ): String {
        val css = buildString {
            append(BASE_AD_AND_UPSELL_CSS)
            append('\n')
            append(YOUTUBE_TOPBAR_REMOVAL_CSS)
            if (hideShorts) {
                append('\n')
                append(SHORTS_HIDING_CSS)
            }
            if (miniPlayerPadding) {
                append('\n')
                append(MINI_PLAYER_SCROLL_PADDING_CSS)
            }
        }
        val quotedCss = JSONObject.quote(css)
        val hideShortsLiteral = if (hideShorts) "true" else "false"

        return """
            (function() {
                var host = (window.location.hostname || '').toLowerCase();
                var isYouTube = host === 'youtube.com' || host.endsWith('.youtube.com');
                var existingStyle = document.getElementById('puretube-cosmetic-style');
                if (!isYouTube) {
                    if (existingStyle && existingStyle.parentNode) {
                        existingStyle.parentNode.removeChild(existingStyle);
                    }
                    return;
                }

                window.__puretubeHideShorts = $hideShortsLiteral;
                var head = document.head || document.documentElement;
                if (head) {
                    var style = existingStyle;
                    if (!style) {
                        style = document.createElement('style');
                        style.id = 'puretube-cosmetic-style';
                        head.appendChild(style);
                    }
                    style.textContent = $quotedCss;
                }

                function applyDomCleanup() {
                    var curHost = (window.location.hostname || '').toLowerCase();
                    if (curHost !== 'youtube.com' && !curHost.endsWith('.youtube.com')) return;

                    var topBars = document.querySelectorAll(
                        'ytm-mobile-topbar-renderer, header.mobile-topbar-header, .mobile-topbar-header-content'
                    );
                    for (var t = 0; t < topBars.length; t++) {
                        topBars[t].style.setProperty('display', 'none', 'important');
                        topBars[t].style.setProperty('height', '0px', 'important');
                    }

                    var topContainers = document.querySelectorAll(
                        '#app, .page-container, ytm-app, ytm-browse, ytm-search'
                    );
                    for (var c = 0; c < topContainers.length; c++) {
                        if (topContainers[c].style.paddingTop && topContainers[c].style.paddingTop !== '0px') {
                            topContainers[c].style.setProperty('padding-top', '0px', 'important');
                        }
                        if (topContainers[c].style.marginTop && topContainers[c].style.marginTop !== '0px') {
                            topContainers[c].style.setProperty('margin-top', '0px', 'important');
                        }
                    }

                    var chipBars = document.querySelectorAll(
                        'ytm-feed-filter-chip-bar-renderer, .chip-bar-contents, ytm-feed-filter-chip-bar-renderer .chip-bar-wrapper'
                    );
                    for (var b = 0; b < chipBars.length; b++) {
                        chipBars[b].style.setProperty('top', '0px', 'important');
                    }

                    var hide = !!window.__puretubeHideShorts;
                    var pivotItems = document.querySelectorAll('ytm-pivot-bar-item-renderer');
                    for (var i = 0; i < pivotItems.length; i++) {
                        var item = pivotItems[i];
                        var text = (item.textContent || '').trim().toLowerCase();
                        var hasShortsIcon = !!item.querySelector('.pivot-shorts, a[href="/shorts"], a[href^="/shorts/"]');
                        if (hasShortsIcon || text === 'shorts') {
                            item.style.display = hide ? 'none' : '';
                        }
                    }

                    var shortsLinks = document.querySelectorAll('a[href^="/shorts/"]');
                    for (var j = 0; j < shortsLinks.length; j++) {
                        var card = shortsLinks[j].closest(
                            'ytm-reel-shelf-renderer, ytm-rich-section-renderer, ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-shorts-lockup-view-model'
                        );
                        if (card) {
                            card.style.display = hide ? 'none' : '';
                        }
                    }

                    var upsells = document.querySelectorAll('ytm-upsell-dialog-renderer');
                    for (var k = 0; k < upsells.length; k++) {
                        var dlg = upsells[k].closest('tp-yt-paper-dialog') || upsells[k];
                        dlg.style.display = 'none';
                    }
                }

                applyDomCleanup();

                if (!window.__puretubeCosmeticObserver && document.documentElement) {
                    window.__puretubeCosmeticObserver = true;
                    var observer = new MutationObserver(function() {
                        applyDomCleanup();
                    });
                    observer.observe(document.documentElement, { childList: true, subtree: true });
                }
            })();
        """.trimIndent()
    }
}
