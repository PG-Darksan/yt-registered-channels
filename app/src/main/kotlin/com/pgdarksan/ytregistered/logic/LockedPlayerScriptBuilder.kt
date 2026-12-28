package com.pgdarksan.ytregistered.logic

import org.json.JSONObject

/**
 * Generates CSS + JS injected into LockedPlayerActivity's WebView:
 *  1. Displays ONLY the video player itself (#player-container-id / <video> + playback controls).
 *     Hides EVERYTHING below and above the video: title below video (already shown in native header),
 *     view count, upload date, likes/dislikes/share/action bar, channel logo/avatar/name/@handle/URL,
 *     subscribe/join, description, comments, related videos, Shorts, topbar, and player watermarks.
 *  2. Monitors location.href & History API to block any navigation away from allowedVideoId.
 *  3. Enforces Autoplay OFF, playback speed (including ads), auto ad-skip, seek-to-resume,
 *     and A-B section repeat for focused learning.
 */
object LockedPlayerScriptBuilder {

    fun buildLockdownCss(): String {
        return """
            html, body, ytm-app, ytm-watch, .page-container {
              background: #000000 !important;
              background-color: #000000 !important;
              margin: 0 !important;
              padding: 0 !important;
              padding-top: 0 !important;
              margin-top: 0 !important;
              overflow: hidden !important;
              height: 100% !important;
              min-height: 0 !important;
            }

            /* Center video player cleanly inside viewport (no top-stuck gap) */
            #player-container-id,
            .player-container,
            .player-container.sticky-player {
              position: fixed !important;
              left: 0 !important;
              right: 0 !important;
              bottom: auto !important;
              width: 100% !important;
              margin: 0 !important;
              padding-top: 0 !important;
              background: #000000 !important;
            }

            #player-container-id:not([data-os-centered]):not([data-os-fullscreen]),
            .player-container:not([data-os-centered]):not([data-os-fullscreen]),
            .player-container.sticky-player:not([data-os-centered]):not([data-os-fullscreen]) {
              top: 50% !important;
              transform: translateY(-50%) !important;
            }

            #player-container-id .player-container {
              position: relative !important;
              top: 0 !important;
              transform: none !important;
            }

            .player-size {
              top: 0 !important;
              margin-top: 0 !important;
              padding-top: 0 !important;
              background: #000000 !important;
            }

            /* Hide EVERYTHING below the video player (title, views, likes, channel logo/handle, comments, related) */
            .watch-below-the-player,
            ytm-single-column-watch-next-results-renderer,
            ytm-slim-video-metadata-section-renderer,
            slim-video-metadata-section-renderer,
            ytm-slim-video-information-renderer,
            .slim-video-metadata-header,
            ytm-watch-next-results-renderer,
            ytm-watch-next-feed,
            ytm-item-section-renderer,
            ytm-section-list-renderer,
            ytm-slim-owner-renderer,
            ytm-video-owner-renderer,
            video-owner-view-model,
            yt-video-owner-view-model,
            ytm-channel-thumbnail-with-link-renderer,
            yt-avatar-shape,
            yt-decorated-avatar-view-model,
            yt-avatar-stack-view-model,
            ytm-subscribe-button-renderer,
            yt-subscribe-button-view-model,
            ytm-slim-video-action-bar-renderer,
            ytm-slim-video-scrollable-action-bar-renderer,
            slim-video-action-bar-renderer,
            video-action-bar-view-model,
            segmented-like-dislike-button-view-model,
            like-button-view-model,
            dislike-button-view-model,
            toggle-button-view-model,
            ytm-like-button-renderer,
            ytm-toggle-button-renderer,
            ytm-comment-section-renderer,
            ytm-comments-entry-point-header-renderer,
            ytm-comments-entry-point-teaser-renderer,
            ytm-engagement-panel-section-list-renderer,
            ytm-video-description-header-renderer,
            ytm-structured-description-content-renderer,
            ytm-metadata-row-container-renderer,
            ytm-companion-slot,
            ytm-promoted-sparkles-web-renderer,
            ytm-merch-shelf-renderer,
            ytm-ticket-shelf-renderer,
            ytm-playlist-panel-renderer,
            ytm-live-chat-frame,
            ytm-chip-cloud-renderer,
            ytm-reel-shelf-renderer,
            ytm-shorts-lockup-view-model,
            ytm-related-item-renderer,
            ytm-compact-autoplay-renderer,
            ytm-compact-video-renderer,
            ytm-video-with-context-renderer,
            #related,
            #comments,
            .related-items,

            /* Topbar, search, logo, pivot bar, open-app, login, banners */
            ytm-mobile-topbar-renderer,
            #mobile-topbar,
            #header-bar,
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
            ytm-statement-banner-renderer,

            /* In-player channel logo, watermark, title link, YouTube logo, share, cards, endscreens, autoplay toggle */
            .branding-img-container,
            .iv-branding,
            .ytp-watermark,
            .annotation,
            .ytp-title,
            .ytp-title-text,
            .ytp-title-channel,
            .ytp-title-channel-logo,
            a.ytp-title-link,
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
            .ytm-autonav-toggle-button-container,
            .ytp-suggestion-set,
            .videowall-endscreen,
            a[href^="/@"],
            a[href*="/channel/"],
            a[href^="/c/"],
            a[href^="/user/"],
            a[href*="/shorts/"],
            button[aria-label*="共有"],
            button[aria-label*="Share"] {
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
            put("playbackRate", playbackRate.coerceIn(TimeFormatter.MIN_RATE, TimeFormatter.MAX_RATE).toDouble())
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
              if (!isFinite(r) || r < 1.0) r = 1.0;
              if (r > 5.0) r = 5.0;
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
              if (el.querySelector && el.querySelector('video, #player-container-id, #movie_player')) return;
              el.style.setProperty('display', 'none', 'important');
              el.style.setProperty('visibility', 'hidden', 'important');
            }

            function findPlayerRoot() {
              var byId = document.getElementById('player-container-id') || document.getElementById('player');
              if (byId && byId.querySelector && byId.querySelector('video')) return byId;
              var mp = document.querySelector('#movie_player, .html5-video-player');
              if (mp) {
                var container = mp.closest ? mp.closest('#player-container-id, .player-container, #player') : null;
                return container || mp;
              }
              var v = document.querySelector('video');
              if (!v) return null;
              return (v.closest && v.closest('#player-container-id, .player-container, #player, #movie_player, .html5-video-player')) || v.parentElement || v;
            }

            function isAllowedPlayerSettingsDialog(el) {
              if (!el) return false;
              var tag = (el.tagName || '').toLowerCase();
              var role = el.getAttribute ? (el.getAttribute('role') || '').toLowerCase() : '';
              if (tag === 'bottom-sheet-container' || tag === 'ytm-dialog-container' || tag === 'dialog' || role === 'dialog') {
                var txt = (el.innerText || '').toLowerCase();
                if (!txt) return true;
                if (txt.indexOf('ログイン') !== -1 || txt.indexOf('sign in') !== -1 ||
                    txt.indexOf('アプリを開く') !== -1 || txt.indexOf('open app') !== -1 ||
                    txt.indexOf('コメント') !== -1 || txt.indexOf('comment') !== -1 ||
                    txt.indexOf('チャンネル登録') !== -1 || txt.indexOf('subscribe') !== -1) {
                  return false;
                }
                return true;
              }
              return false;
            }

            function centerPlayer(playerRoot) {
              if (!playerRoot || !playerRoot.style) return;
              var isFs = !!(document.fullscreenElement || document.webkitFullscreenElement ||
                (playerRoot.classList && playerRoot.classList.contains('ytp-fullscreen')) ||
                document.querySelector('.ytp-fullscreen'));
              if (isFs) {
                playerRoot.setAttribute('data-os-fullscreen', '1');
                playerRoot.removeAttribute('data-os-centered');
                if (playerRoot.style.top !== '0px') playerRoot.style.setProperty('top', '0px', 'important');
                if (playerRoot.style.transform !== 'none') playerRoot.style.setProperty('transform', 'none', 'important');
                return;
              }
              if (playerRoot.hasAttribute('data-os-fullscreen')) {
                playerRoot.removeAttribute('data-os-fullscreen');
              }
              var vh = window.innerHeight || document.documentElement.clientHeight || 0;
              if (vh <= 0) return;
              var rect = playerRoot.getBoundingClientRect ? playerRoot.getBoundingClientRect() : null;
              var h = rect ? rect.height : 0;
              if (!h || h < 50 || h >= vh - 2) {
                var inner = playerRoot.querySelector ? playerRoot.querySelector('#player, .player-size, #movie_player, .html5-video-player, video') : null;
                if (inner && inner.getBoundingClientRect) {
                  var ih = inner.getBoundingClientRect().height;
                  if (ih >= 50 && ih < vh - 2) {
                    h = ih;
                  }
                }
              }
              if (!h || h < 50) return;
              var topPx = Math.max(0, Math.floor((vh - h) / 2));
              var targetTop = topPx + 'px';
              playerRoot.setAttribute('data-os-centered', '1');
              if (playerRoot.style.position !== 'fixed') playerRoot.style.setProperty('position', 'fixed', 'important');
              if (playerRoot.style.left !== '0px') playerRoot.style.setProperty('left', '0px', 'important');
              if (playerRoot.style.right !== '0px') playerRoot.style.setProperty('right', '0px', 'important');
              if (playerRoot.style.bottom !== 'auto') playerRoot.style.setProperty('bottom', 'auto', 'important');
              if (playerRoot.style.marginTop !== '0px') playerRoot.style.setProperty('margin-top', '0px', 'important');
              if (playerRoot.style.top !== targetTop) playerRoot.style.setProperty('top', targetTop, 'important');
              if (playerRoot.style.transform !== 'none') playerRoot.style.setProperty('transform', 'none', 'important');
            }

            /**
             * Strict video-only allowlist: walks up from the video player root to document.body
             * and hides EVERY sibling outside the video player (title, views, likes, channel logo/handle,
             * action bars, description, comments, related videos, topbar, pivot bar).
             */
            function sweepClutterDom() {
              try {
                var playerRoot = findPlayerRoot();
                if (playerRoot) {
                  centerPlayer(playerRoot);
                  var cur = playerRoot;
                  while (cur && cur !== document.body && cur.parentElement) {
                    var parent = cur.parentElement;
                    var kids = parent.children;
                    for (var k = 0; k < kids.length; k++) {
                      var sibling = kids[k];
                      if (sibling === cur) continue;
                      var tag = (sibling.tagName || '').toUpperCase();
                      if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'META') continue;
                      if (isAllowedPlayerSettingsDialog(sibling)) continue;
                      hideEl(sibling);
                    }
                    cur = parent;
                  }
                }

                // Also strip non-playback clutter inside the player overlay itself
                var inPlayerClutter = document.querySelectorAll(
                  '.branding-img-container, .iv-branding, .ytp-watermark, .ytp-title, .ytp-title-channel, ' +
                  '.ytp-youtube-button, .ytp-share-button, .ytp-watch-later-button, .ytp-cards-button, ' +
                  '.ytp-cards-teaser, .ytp-suggested-action, .ytp-ce-element, .ytp-endscreen-content, ' +
                  '.ytm-autonav-toggle-button-container'
                );
                for (var i = 0; i < inPlayerClutter.length; i++) hideEl(inPlayerClutter[i]);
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

            function detectEnded(v, isAd) {
              if (isAd || !v) return false;
              var dur = isFinite(v.duration) ? v.duration : 0;
              if (dur <= 0) return false;
              if (v.ended) return true;
              try {
                var p = document.querySelector('#movie_player, .html5-video-player');
                if (p && (p.className || '').indexOf('ended-mode') !== -1) return true;
              } catch (_) {}
              return false;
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
                      var adNow = detectAd();
                      if (!adNow) {
                        try { this.pause(); } catch (_) {}
                        var durSec = isFinite(this.duration) ? Math.floor(this.duration) : 0;
                        if (durSec > 0 && window.OnlySubBridge && window.OnlySubBridge.onVideoEnded) {
                          try { window.OnlySubBridge.onVideoEnded(durSec); } catch (_) {}
                        }
                      }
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
                  wantsPlay: !!(primary && !primary.paused && !primary.ended),
                  isEnded: detectEnded(primary, isAd),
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
            window.addEventListener('resize', function() { enforce(); });
            window.addEventListener('orientationchange', function() { setTimeout(enforce, 120); });
            document.addEventListener('fullscreenchange', function() { setTimeout(enforce, 60); });
            document.addEventListener('webkitfullscreenchange', function() { setTimeout(enforce, 60); });

            var mo = new MutationObserver(function() { enforce(); });
            mo.observe(document.documentElement || document, { childList: true, subtree: true, attributes: true, attributeFilter: ['class'] });
            setInterval(enforce, 200);

            window.__ONLYSUB__ = {
              updateConfig: function(newCfg, newCss) {
                state.cfg = newCfg;
                if (typeof newCss === 'string') injectStyle(newCss);
                enforce();
              },
              recenter: function() {
                var root = findPlayerRoot();
                if (root) centerPlayer(root);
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
              play: function() {
                var v = document.querySelector('video');
                if (!v) return;
                try {
                  var p = v.play();
                  if (p && p.catch) p.catch(function() {});
                } catch (_) {}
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
            put("playbackRate", rate.coerceIn(TimeFormatter.MIN_RATE, TimeFormatter.MAX_RATE).toDouble())
            put("applyToAds", applyToAds)
            put("autoClickAdSkip", autoClickAdSkip)
        }.toString()
        val cssJson = JSONObject.quote(buildLockdownCss())
        return "if (window.__ONLYSUB__) { window.__ONLYSUB__.updateConfig($cfg, $cssJson); }"
    }

    fun buildRecenterScript(): String =
        "if (window.__ONLYSUB__ && window.__ONLYSUB__.recenter) { window.__ONLYSUB__.recenter(); }"

    fun buildSeekByScript(deltaSec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekBy($deltaSec); }"

    fun buildSeekToScript(seconds: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.seekTo($seconds); }"

    fun buildSetAbLoopScript(startSec: Int, endSec: Int): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.setAbLoop($startSec, $endSec); }"

    fun buildClearAbLoopScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.clearAbLoop(); }"

    fun buildPlayScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.play(); }"

    fun buildPauseAllScript(): String =
        "if (window.__ONLYSUB__) { window.__ONLYSUB__.pauseAll(); }"
}
