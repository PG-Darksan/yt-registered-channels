package com.pgdarksan.ytregistered.logic

/**
 * Generates the JS injected into the in-app YouTube screen (YouTubePickerController):
 *  1. A tap on a video is reported to the app instead of opening the watch page.
 *  2. Picked videos get a frame and a label on their thumbnail.
 *  3. Playback (inline previews included), the bottom tab bar with Shorts / login, and the
 *     "open app" banners are suppressed.
 */
object YouTubePickerScriptBuilder {

    const val BRIDGE_NAME = "DopagakiPickerBridge"

    private const val HIDDEN_CSS = """
        ytm-pivot-bar-renderer, #player-container-id,
        ytm-app-promo, ytm-open-app-button, ytm-open-app-renderer, ytm-open-app,
        ytm-mealbar-promo-renderer, ytm-upsell-dialog-renderer {
          display: none !important;
        }
    """

    // :has() を知らない古い WebView で他のルールまで無効にならないよう、分けて書く。
    private const val HIDE_SHORTS_CSS = """
        ytm-reel-shelf-renderer, ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2 {
          display: none !important;
        }
        grid-shelf-view-model:has(a[href^="/shorts/"]) { display: none !important; }
        ytm-rich-section-renderer:has(a[href^="/shorts/"]) { display: none !important; }
        ytm-video-with-context-renderer:has(a[href^="/shorts/"]) { display: none !important; }
    """

    private const val PICKED_CSS = """
        a[data-dopagaki-picked] {
          outline: 4px solid #22C55E !important;
          outline-offset: -4px !important;
        }
        a[data-dopagaki-picked]::after {
          content: "✓ 選択中" !important;
          position: absolute !important;
          top: 10px !important;
          left: 10px !important;
          z-index: 10 !important;
          padding: 4px 10px !important;
          border-radius: 6px !important;
          background: #22C55E !important;
          color: #111214 !important;
          font-size: 13px !important;
          font-weight: bold !important;
          line-height: 1.4 !important;
          white-space: nowrap !important;
        }
    """

    fun buildInstallScript(hideShorts: Boolean, pickedIds: Collection<String>): String {
        val css = HIDDEN_CSS + PICKED_CSS + if (hideShorts) HIDE_SHORTS_CSS else ""
        return """
            (function () {
              var ids = ${toJsArray(pickedIds)};
              if (window.__dopagakiPicker) { window.__dopagakiPicker.setPicked(ids); return; }

              var VIDEO_LINKS = 'a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"], a[href*="youtu.be/"]';
              var THUMBNAIL = 'img, yt-image, ytm-thumbnail-cover';
              var HEADING = 'h3, h4, [role="heading"]';
              var CARD = 'ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-playlist-video-renderer, ' +
                'ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, yt-lockup-view-model';
              var MARK = 'data-dopagaki-picked';
              var picked = {};

              function videoIdOf(link) {
                try {
                  var u = new URL(link.getAttribute('href'), location.href);
                  var parts = u.pathname.split('/').filter(Boolean);
                  var id = null;
                  if (u.hostname === 'youtu.be') id = parts[0];
                  else if (!/(^|\.)youtube\.com$/.test(u.hostname)) return null;
                  else if (parts[0] === 'watch') id = u.searchParams.get('v');
                  else if (parts[0] === 'shorts' || parts[0] === 'live') id = parts[1];
                  return id && /^[A-Za-z0-9_-]{11}$/.test(id) ? id : null;
                } catch (e) { return null; }
              }

              function findVideoLink(target) {
                if (!target || !target.closest) return null;
                var link = target.closest('a[href]');
                if (link) return videoIdOf(link) ? link : null;
                if (target.closest('button, [role="button"], input')) return null;
                var card = target.closest(CARD);
                var inCard = card ? card.querySelector(VIDEO_LINKS) : null;
                return inCard && videoIdOf(inCard) ? inCard : null;
              }

              function titleOf(link, id) {
                var heading = link.querySelector(HEADING);
                if (!heading) {
                  var same = document.querySelectorAll(VIDEO_LINKS);
                  for (var i = 0; i < same.length && !heading; i++) {
                    if (videoIdOf(same[i]) === id) heading = same[i].querySelector(HEADING);
                  }
                }
                var text = heading ? heading.textContent : (link.getAttribute('aria-label') || '');
                return text.replace(/\s+/g, ' ').trim().slice(0, 200);
              }

              function markPicked() {
                var links = document.querySelectorAll(VIDEO_LINKS);
                for (var i = 0; i < links.length; i++) {
                  var link = links[i];
                  var id = videoIdOf(link);
                  var on = !!(id && picked[id] && link.querySelector(THUMBNAIL));
                  if (on === link.hasAttribute(MARK)) continue;
                  if (on) {
                    if (getComputedStyle(link).position === 'static') link.style.position = 'relative';
                    link.setAttribute(MARK, '');
                  } else {
                    link.removeAttribute(MARK);
                  }
                }
              }

              var markTimer = 0;
              function scheduleMark() {
                if (markTimer) return;
                markTimer = setTimeout(function () { markTimer = 0; markPicked(); }, 150);
              }

              window.addEventListener('click', function (e) {
                var link = findVideoLink(e.target);
                if (!link) return;
                e.preventDefault();
                e.stopImmediatePropagation();
                var id = videoIdOf(link);
                $BRIDGE_NAME.onVideoTapped(id, titleOf(link, id));
              }, true);

              window.addEventListener('play', function (e) {
                if (e.target && e.target.pause) { e.target.muted = true; e.target.pause(); }
              }, true);

              window.__dopagakiPicker = {
                setPicked: function (list) {
                  picked = {};
                  list.forEach(function (id) { picked[id] = true; });
                  markPicked();
                }
              };

              var style = document.createElement('style');
              style.textContent = ${toJsString(css)};
              (document.head || document.documentElement).appendChild(style);
              new MutationObserver(scheduleMark).observe(document.documentElement, {
                childList: true, subtree: true, attributes: true, attributeFilter: ['href']
              });
              window.__dopagakiPicker.setPicked(ids);
            })();
        """.trimIndent()
    }

    fun buildSetPickedScript(pickedIds: Collection<String>): String =
        "window.__dopagakiPicker && window.__dopagakiPicker.setPicked(${toJsArray(pickedIds)});"

    private fun toJsArray(ids: Collection<String>): String =
        ids.filter { YouTubePickerPolicy.isVideoId(it) }.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }

    private fun toJsString(css: String): String =
        "\"" + css.replace("\\", "\\\\").replace("\"", "\\\"").replace(Regex("\\s*\\n\\s*"), " ") + "\""
}
