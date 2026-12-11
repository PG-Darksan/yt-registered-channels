package com.pgdarksan.ytregistered.logic

import org.json.JSONObject

/**
 * Generates CSS + JS injected into LockedPlayerActivity's WebView:
 *  1. Strips everything except the video player itself and the video title:
 *     hides channel logo/avatar, channel owner row, subscribe/join, views/date/description,
 *     like/dislike/share/action bar, comments, related videos, Shorts, player watermarks,
 *     top search bar, YouTube logo, login prompts, and Open-App banners.
 *  2. Monitors location.href & History API to block any navigation away from allowedVideoId.
 *  3. Enforces Autoplay OFF, playback speed (including ads), auto ad-skip, seek-to-resume,
 *     and A-B section repeat for focused learning.
 */
object LockedPlayerScriptBuilder {

    fun buildLockdownCss(): String {
        return """
            html, body, ytm-app, ytm-watch, .watch-below-the-player,
            ytm-single-column-watch-next-results-renderer,
            ytm-slim-video-metadata-section-renderer,
            ytm-slim-video-information-renderer {
              background: #111214 !important;
              background-color: #111214 !important;
              color: #F4F4F5 !important;
            }

            /* Keep video title clean and non-interactive (no channel/description drawer) */
            ytm-slim-video-information-renderer,
            .slim-video-metadata-header {
              pointer-events: none !important;
              border: none !important;
              box-shadow: none !important;
            }
            h2.slim-video-information-title,
            .slim-video-metadata-header h2,
            ytm-slim-video-information-renderer h2 {
              color: #F4F4F5 !important;
              font-size: 15px !important;
              line-height: 1.45 !important;
              padding: 4px 2px !important;
            }

            /* Topbar, search, logo, open-app, login */
            ytm-mobile-topbar-renderer,
            #mobile-topbar,
            header.mobile-topbar-header,
            ytm-topbar-logo-renderer,
            ytm-logo-entity,
            ytm-pivot-bar-renderer,
            ytm-app-promo, ytm-open-app-button, ytm-open-app-renderer, ytm-open-app,
            a[aria-label*="アプリを開く"], button[aria-label*="アプリを開く"],
            a[aria-label*="Open app"], button[aria-label*="Open app"],
            ytm-sign-in-button-renderer, .sign-in-button,
            a[href*="accounts.google.com"], a[href*="ServiceLogin"],
            button[aria-label*="ログイン"], a[aria-label*="ログイン"],
            button[aria-label*="Sign in"], a[aria-label*="Sign in"],
            ytm-mealbar-promo-renderer, ytm-upsell-dialog-renderer,
            ytm-statement-banner-renderer, bottom-sheet-container,

            /* In-player channel watermark, logo, share, cards, endscreens */
            .branding-img-container,
            .iv-branding,
            .ytp-watermark,
            .annotation,
            .ytp-title-channel,
            .ytp-title-channel-logo,
            .ytp-youtube-button,
            .ytp-share-button,
            .ytp-watch-later-button,
            .ytp-cards-button,
            .ytp-cards-teaser,
            .ytp-suggested-action,
            .ytm-paid-content-overlay,
            .ytp-ce-element,
            .ytp-endscreen-content,
            .ytp-autonav-endscreen-upnext-container,
            .ytp-suggestion-set,
            .videowall-endscreen,

            /* Related / recommended / Shorts / playlists / merch / live chat / promos */
            ytm-watch-next-results-renderer,
            ytm-item-section-renderer[section-identifier="related-items"],
            ytm-related-item-renderer,
            ytm-compact-autoplay-renderer,
            ytm-compact-video-renderer,
            ytm-video-with-context-renderer,
            ytm-reel-shelf-renderer,
            ytm-shorts-lockup-view-model,
            ytm-watch-next-feed,
            ytm-companion-slot,
            ytm-promoted-sparkles-web-renderer,
            ytm-merch-shelf-renderer,
            ytm-ticket-shelf-renderer,
            ytm-playlist-panel-renderer,
            ytm-live-chat-frame,
            ytm-chip-cloud-renderer,
            ytm-slim-video-metadata-section-renderer ~ *,
            .related-items,
            #related,
            a[href*="/shorts/"],

            /* Comments (always hidden) */
            ytm-comment-section-renderer,
            ytm-comments-entry-point-header-renderer,
            ytm-comments-entry-point-teaser-renderer,
            ytm-item-section-renderer[section-identifier="comment-item-section"],
            ytm-engagement-panel-section-list-renderer,
            [target-id="engagement-panel-comments-section"],
            .comment-section-header-renderer,
            #comments,

            /* Channel logo, avatar, owner bar, subscribe, join (always hidden) */
            ytm-subscribe-button-renderer,
            yt-subscribe-button-view-model,
            ytm-slim-owner-renderer,
            ytm-video-owner-renderer,
            video-owner-view-model,
            yt-video-owner-view-model,
            ytm-channel-thumbnail-with-link-renderer,
            yt-avatar-shape,
            yt-decorated-avatar-view-model,
            yt-avatar-stack-view-model,
            .slim-owner-icon-and-title,
            .slim-owner-profile-icon,
            .slim-owner-channel-name,
            .slim-owner-bylines,
            .slim-owner-subscribe-button,
            .subscribe-button,
            a[href^="/@"],
            a[href*="/channel/"],
            a[href^="/c/"],
            a[href^="/user/"],
            button[aria-label*="チャンネル登録"],
            button[aria-label*="Subscribe"],
            button[aria-label*="メンバー"],
            button[aria-label*="Join"],
            c3-material-button-renderer[aria-label*="登録"],

            /* Views, publish date, "...more", description teaser, hashtags */
            .slim-video-information-empty-badge,
            .slim-video-information-subtitle,
            .slim-video-information-show-more,
            .slim-video-information-content .secondary-text,
            .slim-video-information-content .subhead,
            ytm-slim-video-information-renderer .secondary-text,
            ytm-slim-video-information-renderer .subhead,
            ytm-slim-video-information-renderer c3-icon,
            ytm-slim-video-information-renderer svg,
            ytm-slim-video-information-renderer img,
            ytm-video-description-header-renderer,
            ytm-structured-description-content-renderer,
            ytm-metadata-row-container-renderer,

            /* Like / Dislike / Share / Save / Action bar (always hidden) */
            ytm-slim-video-action-bar-renderer,
            ytm-slim-video-scrollable-action-bar-renderer,
            slim-video-action-bar-renderer,
            video-action-bar-view-model,
            .slim-video-action-bar-actions,
            segmented-like-dislike-button-view-model,
            like-button-view-model,
            dislike-button-view-model,
            toggle-button-view-model,
            ytm-like-button-renderer,
            ytm-toggle-button-renderer,
            button[aria-label*="高く評価"],
            button[aria-label*="低く評価"],
            button[aria-label*="Like"],
            button[aria-label*="Dislike"],
            button[aria-label*="共有"],
            button[aria-label*="Share"],
            button[aria-label*="保存"],
            button[aria-label*="オフライン"],
            button[aria-label*="クリップ"],
            button[aria-label*="Clip"],
            button[aria-label*="リミックス"],
            button[aria-label*="Remix"],
            .slim-video-metadata-actions,
            .badge-shape-wiz__text {
              display: none !important;
              visibility: hidden !important;
              height: 0 !important;
              max-height: 0 !important;
              overflow: hidden !important;
              margin: 0 !important;
              padding: 0 !important;
              pointer-events: none !important;
            }
        """.trimIndent()
    }

    fun buildBootstrapScript(
        allowedVideoId: String,
        playbackRate: Float,
        applyToAds: Boolean,
        autoClickAdSkip: Boolean = true
    ): String {
        val cfg = JSONObject().apply {
            put("allowedVideoId", allowedVideoId)
            put("playbackRate", playbackRate.coerceIn(0.25f, 16.0f).toDouble())
            put("applyToAds", applyToAds)
            put("autoClickAdSkip", autoClickAdSkip)
        }.toString()
        val cssJson = JSONObject.quote(buildLockdownCss())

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
              lastReport: 0,
              abStart: -1,
              abEnd: -1
            };

            function isVisible(el) {
              if (!el) return false;
              var style = window.getComputedStyle ? window.getComputedStyle(el) : null;
              if (style && (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0')) return false;
              var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
              return !rect || (rect.width > 0 && rect.height > 0);
            }

            function detectAd() {
              try {
                var p = document.querySelector('#movie_player, .html5-video-player');
                if (p && ((p.className || '').indexOf('ad-showing') !== -1 || (p.className || '').indexOf('ad-interrupting') !== -1)) {
                  return true;
                }
                if (document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytp-ad-simple-ad-badge, .ytp-ad-skip-button-modern, ytm-ad-badge-renderer')) {
                  return true;
                }
              } catch (_) {}
              return false;
            }

            function maybeClickAdSkip(isAd) {
              if (!isAd || !state.cfg.autoClickAdSkip) return;
              try {
                var skipBtns = document.querySelectorAll(
                  '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[class*="skip-ad"]'
                );
                for (var i = 0; i < skipBtns.length; i++) {
                  if (isVisible(skipBtns[i])) { skipBtns[i].click(); break; }
                }
              } catch (_) {}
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

            if (defRateDesc && defRateDesc.configurable && defRateDesc.set && defRateDesc.get) {
              try {
                Object.defineProperty(HTMLMediaElement.prototype, 'defaultPlaybackRate', {
                  configurable: true,
                  enumerable: defRateDesc.enumerable,
                  get: function() { return defRateDesc.get.call(this); },
                  set: function(val) {
                    if (state.internalSetting) return defRateDesc.set.call(this, val);
                    return defRateDesc.set.call(this, desiredRate(detectAd()));
                  }
                });
              } catch (_) {}
            }

            function hideEl(el) {
              if (!el || !el.style) return;
              if (el.querySelector && el.querySelector('video, #player-container-id, .player-container, #movie_player')) return;
              el.style.setProperty('display', 'none', 'important');
            }

            /**
             * Strict allowlist sweeper: below the video player, keep ONLY the video title heading.
             * Removes channel logos, avatars, owner bars, views/date, action buttons, comments, related videos.
             */
            function sweepClutterDom() {
              try {
                var sel = [
                  'ytm-comment-section-renderer',
                  'ytm-comments-entry-point-header-renderer',
                  'ytm-comments-entry-point-teaser-renderer',
                  'ytm-subscribe-button-renderer',
                  'yt-subscribe-button-view-model',
                  'ytm-slim-owner-renderer',
                  'ytm-video-owner-renderer',
                  'video-owner-view-model',
                  'yt-video-owner-view-model',
                  'ytm-channel-thumbnail-with-link-renderer',
                  'yt-avatar-shape',
                  'yt-decorated-avatar-view-model',
                  'yt-avatar-stack-view-model',
                  'ytm-slim-video-action-bar-renderer',
                  'ytm-slim-video-scrollable-action-bar-renderer',
                  'slim-video-action-bar-renderer',
                  'video-action-bar-view-model',
                  'segmented-like-dislike-button-view-model',
                  'like-button-view-model',
                  'dislike-button-view-model',
                  'ytm-like-button-renderer',
                  '.branding-img-container',
                  '.iv-branding',
                  '.ytp-watermark',
                  '.ytp-title-channel',
                  '.ytp-youtube-button'
                ].join(',');
                var nodes = document.querySelectorAll(sel);
                for (var i = 0; i < nodes.length; i++) hideEl(nodes[i]);

                // Allowlist walk below the player: keep ONLY the path to the title heading
                var below = document.querySelector('.watch-below-the-player, ytm-single-column-watch-next-results-renderer');
                if (below) {
                  var titleEl = below.querySelector(
                    'h2.slim-video-information-title, .slim-video-metadata-header h2, ytm-slim-video-information-renderer h2, h2[class*="title"], h1'
                  );
                  if (titleEl) {
                    var cur = titleEl;
                    while (cur && cur !== below && cur.parentElement) {
                      var parent = cur.parentElement;
                      var kids = parent.children;
                      for (var k = 0; k < kids.length; k++) {
                        if (kids[k] !== cur) hideEl(kids[k]);
                      }
                      cur = parent;
                    }
                  }
                }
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

            function enforceAbLoop(v, isAd) {
              if (isAd || !v) return;
              if (state.abStart >= 0 && state.abEnd > state.abStart && isFinite(v.currentTime)) {
                if (v.currentTime >= state.abEnd || v.currentTime < state.abStart - 0.5) {
                  try { v.currentTime = state.abStart; } catch (_) {}
                }
              }
            }

            function enforce() {
              if (!checkLock()) return;
              sweepClutterDom();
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
                  enforceAbLoop(v, isAd);
                  if (!v.__osBound) {
                    v.__osBound = true;
                    var evts = ['play', 'playing', 'loadedmetadata', 'loadeddata', 'canplay', 'ratechange'];
                    for (var k = 0; k < evts.length; k++) {
                      v.addEventListener(evts[k], function() { enforce(); }, { passive: true });
                    }
                    v.addEventListener('timeupdate', function() {
                      enforceAbLoop(this, detectAd());
                    }, { passive: true });
                    v.addEventListener('ended', function() {
                      if (!detectAd()) { try { this.pause(); } catch (_) {} }
                    }, { passive: true });
                  }
                }
              } finally {
                state.internalSetting = false;
              }

              maybeClickAdSkip(isAd);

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
              seekTo: function(targetSec) {
                var t = Number(targetSec || 0);
                if (t < 0) return;
                var attempts = 0;
                function trySeek() {
                  attempts++;
                  var v = document.querySelector('video');
                  if (v && v.readyState >= 1 && !detectAd()) {
                    try { v.currentTime = t; } catch (_) {}
                    return;
                  }
                  if (attempts < 32) setTimeout(trySeek, 250);
                }
                trySeek();
              },
              setAbLoop: function(startSec, endSec) {
                state.abStart = Number(startSec);
                state.abEnd = Number(endSec);
                var v = document.querySelector('video');
                if (v && state.abStart >= 0 && state.abEnd > state.abStart) {
                  enforceAbLoop(v, detectAd());
                }
              },
              clearAbLoop: function() {
                state.abStart = -1;
                state.abEnd = -1;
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

    fun buildUpdateRateScript(
        allowedVideoId: String,
        rate: Float,
        applyToAds: Boolean,
        autoClickAdSkip: Boolean = true
    ): String {
        val cfg = JSONObject().apply {
            put("allowedVideoId", allowedVideoId)
            put("playbackRate", rate.coerceIn(0.25f, 16.0f).toDouble())
            put("applyToAds", applyToAds)
            put("autoClickAdSkip", autoClickAdSkip)
        }.toString()
        val cssJson = JSONObject.quote(buildLockdownCss())
        return "if (window.__ONLYSUB__) { window.__ONLYSUB__.updateConfig($cfg, $cssJson); }"
    }

    fun buildSeekByScript(deltaSec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekBy($deltaSec); }"

    fun buildSeekToScript(seconds: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekTo($seconds); }"

    fun buildSetAbLoopScript(startSec: Int, endSec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.setAbLoop($startSec, $endSec); }"

    fun buildClearAbLoopScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.clearAbLoop(); }"

    fun buildPauseAllScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.pauseAll(); }"
}
