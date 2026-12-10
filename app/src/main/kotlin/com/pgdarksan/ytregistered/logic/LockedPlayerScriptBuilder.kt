package com.pgdarksan.ytregistered.logic

import org.json.JSONObject

/**
 * Generates CSS + JS injected into LockedPlayerActivity's WebView:
 *  1. Completely hides ALL recommendations, related videos, top search bar, YouTube logo,
 *     Shorts, end-screen suggested cards, comments, login prompts, and Open-App banners.
 *  2. Monitors location.href & History API every 200ms: if YouTube attempts to navigate or
 *     auto-advance to ANY videoId other than allowedVideoId, immediately pauses and blocks!
 *  3. Forces Autoplay OFF and supports playback speed control (including ads).
 */
object LockedPlayerScriptBuilder {

    fun buildLockdownCss(hideCommentsAndMetrics: Boolean): String {
        val sb = StringBuilder()
        sb.append(
            """
            /* Hide top navigation bar, search, YouTube logo, open-app & sign-in prompts */
            ytm-mobile-topbar-renderer,
            #mobile-topbar,
            header.mobile-topbar-header,
            ytm-topbar-logo-renderer,
            ytm-pivot-bar-renderer,
            ytm-app-promo, ytm-open-app-button, ytm-open-app-renderer, ytm-open-app,
            a[aria-label*="アプリを開く"], button[aria-label*="アプリを開く"],
            a[aria-label*="Open app"], button[aria-label*="Open app"],
            ytm-sign-in-button-renderer, .sign-in-button,
            a[href*="accounts.google.com"], a[href*="ServiceLogin"],
            button[aria-label*="ログイン"], a[aria-label*="ログイン"],
            button[aria-label*="Sign in"], a[aria-label*="Sign in"],
            ytm-mealbar-promo-renderer, ytm-upsell-dialog-renderer,

            /* Strictly hide ALL related/recommended/up-next/Shorts/endscreen videos */
            ytm-watch-next-results-renderer,
            ytm-item-section-renderer[section-identifier="related-items"],
            ytm-related-item-renderer,
            ytm-compact-autoplay-renderer,
            ytm-compact-video-renderer,
            ytm-video-with-context-renderer,
            ytm-reel-shelf-renderer,
            ytm-shorts-lockup-view-model,
            ytm-watch-next-feed,
            ytm-slim-video-metadata-section-renderer ~ ytm-item-section-renderer,
            .related-items,
            #related,
            .ytp-ce-element,
            .ytp-endscreen-content,
            .ytp-autonav-endscreen-upnext-container,
            .ytp-suggestion-set,
            .videowall-endscreen,
            a[href*="/shorts/"] {
              display: none !important;
              visibility: hidden !important;
              height: 0 !important;
              max-height: 0 !important;
              overflow: hidden !important;
              pointer-events: none !important;
            }

            /* Prevent clicking channel avatar/links out of the locked player */
            ytm-slim-owner-renderer a,
            ytm-video-owner-renderer a {
              pointer-events: none !important;
            }
            """.trimIndent()
        ).append("\n")

        if (hideCommentsAndMetrics) {
            sb.append(
                """
                ytm-comment-section-renderer,
                ytm-comments-entry-point-header-renderer,
                ytm-item-section-renderer[section-identifier="comment-item-section"],
                #comments,
                ytm-slim-video-action-bar-renderer,
                ytm-like-button-renderer,
                ytm-subscribe-button-renderer {
                  display: none !important;
                  visibility: hidden !important;
                  height: 0 !important;
                  max-height: 0 !important;
                  overflow: hidden !important;
                }
                """.trimIndent()
            ).append("\n")
        }

        return sb.toString()
    }

    fun buildBootstrapScript(
        allowedVideoId: String,
        playbackRate: Float,
        applyToAds: Boolean,
        hideCommentsAndMetrics: Boolean
    ): String {
        val cfg = JSONObject().apply {
            put("allowedVideoId", allowedVideoId)
            put("playbackRate", playbackRate.coerceIn(0.25f, 16.0f).toDouble())
            put("applyToAds", applyToAds)
        }.toString()
        val cssJson = JSONObject.quote(buildLockdownCss(hideCommentsAndMetrics))

        return """
        (function() {
          try {
            var CFG = $cfg;
            var CSS_TEXT = $cssJson;

            function injectStyle(css) {
              var id = '__ONLYSUB_LOCK_STYLE__';
              var el = document.getElementById(id);
              if (!el) {
                el = document.createElement('style');
                el.id = id;
                el.type = 'text/css';
                (document.head || document.documentElement || document.body).appendChild(el);
              }
              el.textContent = css;
            }
            injectStyle(CSS_TEXT);

            if (window.__ONLYSUB__) {
              window.__ONLYSUB__.updateConfig(CFG, CSS_TEXT);
              return true;
            }

            var rateDesc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'playbackRate');
            var defRateDesc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'defaultPlaybackRate');

            var state = {
              cfg: CFG,
              internalSetting: false,
              lastReport: 0
            };

            function detectAd() {
              try {
                var p = document.querySelector('#movie_player, .html5-video-player');
                if (p && ((p.className || '').indexOf('ad-showing') !== -1 || (p.className || '').indexOf('ad-interrupting') !== -1)) {
                  return true;
                }
                if (document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay')) return true;
              } catch (_) {}
              return false;
            }

            function desiredRate(isAd) {
              var r = isAd ? (state.cfg.applyToAds ? Number(state.cfg.playbackRate) : 1.0) : Number(state.cfg.playbackRate);
              if (!isFinite(r) || r < 0.25) r = 1.0;
              if (r > 16.0) r = 16.0;
              return r;
            }

            function nativeGetRate(v) {
              try { return rateDesc && rateDesc.get ? rateDesc.get.call(v) : v.playbackRate; } catch (_) { return 1.0; }
            }
            function nativeSetRate(v, val) {
              try {
                if (rateDesc && rateDesc.set) rateDesc.set.call(v, val); else v.playbackRate = val;
                if (defRateDesc && defRateDesc.set) defRateDesc.set.call(v, val);
              } catch (_) {}
            }

            if (rateDesc && rateDesc.configurable && rateDesc.set && rateDesc.get) {
              try {
                Object.defineProperty(HTMLMediaElement.prototype, 'playbackRate', {
                  configurable: true,
                  enumerable: rateDesc.enumerable,
                  get: function() { return rateDesc.get.call(this); },
                  set: function(val) {
                    if (state.internalSetting) return rateDesc.set.call(this, val);
                    return rateDesc.set.call(this, desiredRate(detectAd()));
                  }
                });
              } catch (_) {}
            }

            function extractVideoId(href) {
              try {
                var u = new URL(href);
                if (u.pathname === '/watch') return u.searchParams.get('v') || '';
              } catch (_) {}
              return '';
            }

            function checkLock() {
              var href = String(location.href || '');
              var currentVid = extractVideoId(href);
              if (href && href !== 'about:blank' && currentVid !== state.cfg.allowedVideoId) {
                var vids = document.querySelectorAll('video, audio');
                for (var i = 0; i < vids.length; i++) { try { vids[i].pause(); } catch (_) {} }
                if (window.OnlySubBridge && window.OnlySubBridge.onUnauthorizedNavigation) {
                  window.OnlySubBridge.onUnauthorizedNavigation(href);
                }
                return false;
              }
              return true;
            }

            function enforce() {
              if (!checkLock()) return;
              var isAd = detectAd();
              var target = desiredRate(isAd);
              var vids = document.querySelectorAll('video');
              state.internalSetting = true;
              try {
                for (var i = 0; i < vids.length; i++) {
                  var v = vids[i];
                  if (Math.abs(nativeGetRate(v) - target) > 0.01) nativeSetRate(v, target);
                  try {
                    if ('preservesPitch' in v) v.preservesPitch = true;
                    if ('webkitPreservesPitch' in v) v.webkitPreservesPitch = true;
                  } catch (_) {}
                  if (!v.__osBound) {
                    v.__osBound = true;
                    v.addEventListener('ended', function() {
                      if (!detectAd()) { try { this.pause(); } catch (_) {} }
                    }, { passive: true });
                  }
                }
              } finally {
                state.internalSetting = false;
              }

              // Force autoplay OFF
              try {
                var autoBtns = document.querySelectorAll(
                  'button[aria-label*="自動再生"][aria-checked="true"], button[aria-label*="Autoplay"][aria-checked="true"]'
                );
                for (var j = 0; j < autoBtns.length; j++) autoBtns[j].click();
              } catch (_) {}

              var now = Date.now();
              if (now - state.lastReport >= 400 && window.OnlySubBridge && window.OnlySubBridge.onPlayerState) {
                state.lastReport = now;
                var primary = vids.length > 0 ? vids[0] : null;
                var payload = {
                  currentTime: primary && isFinite(primary.currentTime) ? Math.floor(primary.currentTime) : 0,
                  duration: primary && isFinite(primary.duration) ? Math.floor(primary.duration) : 0,
                  isPlaying: !!(primary && !primary.paused && !primary.ended && primary.readyState >= 2),
                  isAd: !!isAd
                };
                try { window.OnlySubBridge.onPlayerState(JSON.stringify(payload)); } catch (_) {}
              }
            }

            function wrapHistory(m) {
              var orig = history[m];
              if (!orig) return;
              history[m] = function() {
                var r = orig.apply(this, arguments);
                setTimeout(enforce, 30);
                return r;
              };
            }
            wrapHistory('pushState');
            wrapHistory('replaceState');
            window.addEventListener('popstate', function() { setTimeout(enforce, 30); });

            var mo = new MutationObserver(function() { enforce(); });
            mo.observe(document.documentElement || document, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] });
            setInterval(enforce, 200);

            window.__ONLYSUB__ = {
              updateConfig: function(newCfg, newCss) {
                state.cfg = newCfg;
                if (typeof newCss === 'string') injectStyle(newCss);
                enforce();
              },
              seekBy: function(delta) {
                var v = document.querySelector('video');
                if (v && isFinite(v.currentTime)) {
                  var next = Math.max(0, v.currentTime + Number(delta || 0));
                  if (isFinite(v.duration) && v.duration > 0) next = Math.min(v.duration, next);
                  v.currentTime = next;
                }
              },
              seekTo: function(sec) {
                var t = Number(sec || 0);
                if (t <= 0) return;
                var tries = 0;
                function go() {
                  tries++;
                  var v = document.querySelector('video');
                  if (v && v.readyState >= 1 && !detectAd()) { v.currentTime = t; return; }
                  if (tries < 30) setTimeout(go, 250);
                }
                go();
              },
              pauseAll: function() {
                var vids = document.querySelectorAll('video, audio');
                for (var i = 0; i < vids.length; i++) { try { vids[i].pause(); } catch (_) {} }
              }
            };
            enforce();
          } catch (_) {}
          return true;
        })();
        """.trimIndent()
    }

    fun buildUpdateRateScript(allowedVideoId: String, rate: Float, applyToAds: Boolean, hideComments: Boolean): String {
        val cfg = JSONObject().apply {
            put("allowedVideoId", allowedVideoId)
            put("playbackRate", rate.coerceIn(0.25f, 16.0f).toDouble())
            put("applyToAds", applyToAds)
        }.toString()
        val cssJson = JSONObject.quote(buildLockdownCss(hideComments))
        return "if (window.__ONLYSUB__) { window.__ONLYSUB__.updateConfig($cfg, $cssJson); }"
    }

    fun buildSeekByScript(deltaSec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekBy($deltaSec); }"

    fun buildSeekToScript(sec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekTo($sec); }"

    fun buildPauseAllScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.pauseAll(); }"
}
