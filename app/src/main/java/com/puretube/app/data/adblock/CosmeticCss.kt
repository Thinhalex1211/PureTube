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

    companion object {
        private const val PREFS_NAME = "puretube_prefs"
        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_DEFAULT_WEBVIEW_PLAYBACK = "default_webview_playback"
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

    /**
     * Generates an idempotent JavaScript snippet that updates PureTube's cosmetic `<style>`
     * element and synchronizes Shorts visibility cleanly even on older Android WebViews.
     */
    fun buildInjectionScript(hideShorts: Boolean): String {
        val css = if (hideShorts) {
            BASE_AD_AND_UPSELL_CSS + "\n" + SHORTS_HIDING_CSS
        } else {
            BASE_AD_AND_UPSELL_CSS
        }
        val quotedCss = JSONObject.quote(css)
        val hideShortsLiteral = if (hideShorts) "true" else "false"

        return """
            (function() {
                window.__puretubeHideShorts = $hideShortsLiteral;
                var head = document.head || document.documentElement;
                if (head) {
                    var style = document.getElementById('puretube-cosmetic-style');
                    if (!style) {
                        style = document.createElement('style');
                        style.id = 'puretube-cosmetic-style';
                        head.appendChild(style);
                    }
                    style.textContent = $quotedCss;
                }

                function applyDomCleanup() {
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
