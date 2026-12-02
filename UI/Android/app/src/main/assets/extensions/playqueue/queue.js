/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird Play Queue helper: when the page's video finishes, ask the
// browser to advance the play queue by navigating to a scheme the app
// intercepts (ladybird-queue://next). If the queue is empty the app
// denies the navigation and nothing happens.
(function () {
  "use strict";

  // Background-play keepalive. Diagnosis on a real build showed the
  // app's media foreground service stays alive and foreground when
  // the app is backgrounded, yet YouTube playback still stops: the
  // page itself pauses the video when it learns it became hidden
  // (the visibilitychange path), and the media session then simply
  // reports that pause. So the page must never learn it was hidden:
  // report the document as permanently visible and swallow the
  // visibilitychange event before the page's listeners see it.
  //
  // This MUST run in the page's own script world. A first version
  // did the defineProperty from this content script directly and
  // changed nothing on device: content scripts see DOM objects
  // through Xray wrappers, so properties defined there are
  // invisible to page code. Injecting a <script> element runs the
  // same code as the page itself, where it takes effect.
  try {
    var keepalive = document.createElement("script");
    keepalive.textContent =
      "(function () {\n" +
      "  try {\n" +
      "    Object.defineProperty(document, 'hidden', {\n" +
      "      get: function () { return false; }, configurable: true\n" +
      "    });\n" +
      "    Object.defineProperty(document, 'visibilityState', {\n" +
      "      get: function () { return 'visible'; }, configurable: true\n" +
      "    });\n" +
      "    var swallow = function (event) {\n" +
      "      event.stopImmediatePropagation();\n" +
      "    };\n" +
      "    document.addEventListener('visibilitychange', swallow, true);\n" +
      "    window.addEventListener('visibilitychange', swallow, true);\n" +
      "  } catch (e) {}\n" +
      "})();";
    (document.documentElement || document.head).appendChild(keepalive);
    keepalive.remove();
  } catch (e) {
    // If injection is refused, background playback keeps its old
    // behavior; nothing else here depends on it.
  }
  var attachedTo = null;
  function onEnded() {
    window.location.href = "ladybird-queue://next";
  }
  function attach() {
    var video = document.querySelector("video");
    if (video && video !== attachedTo) {
      attachedTo = video;
      video.addEventListener("ended", onEnded);
    }
  }
  window.setInterval(attach, 1500);
  attach();

  // Timestamp ("bookmark") sharing: the app holds a native port to
  // this script and asks for the playback position; the reply lets
  // it build a youtu.be?t= link, mirroring YouTube's own
  // share-at-current-time feature.
  //
  // The position lookup has to be careful: a YouTube page can hold
  // several <video> elements (the player, a miniplayer, previews),
  // and the first one in DOM order is not necessarily the one
  // playing — reading its currentTime yields 0 and the shared link
  // silently loses its timestamp. Prefer the element that is
  // actually playing, then the largest position any element has,
  // then the player API's own clock.
  function playbackSeconds() {
    var best = -1;
    var videos = document.querySelectorAll("video");
    for (var i = 0; i < videos.length; i++) {
      var t = videos[i].currentTime || 0;
      if (!videos[i].paused && t > 0) return t;
      if (t > best) best = t;
    }
    if (best > 0) return best;
    try {
      var player = document.getElementById("movie_player");
      if (player && typeof player.getCurrentTime === "function") {
        var pt = player.getCurrentTime();
        if (pt > 0) return pt;
      }
    } catch (e) {
      // Player API not exposed on this page variant; fall through.
    }
    return best;
  }

  function currentVideoId() {
    var params = new URLSearchParams(window.location.search);
    var v = params.get("v");
    if (v) return v;
    var m = /[?&]v=([A-Za-z0-9_-]{6,})/.exec(window.location.href);
    return m ? m[1] : "";
  }

  function connectPort() {
    try {
      var port = browser.runtime.connectNative("browser");
      port.onMessage.addListener(function (msg) {
        if (!msg || msg.type !== "getTimestamp") return;
        port.postMessage({
          type: "timestamp",
          seconds: playbackSeconds(),
          videoId: currentVideoId(),
          title: document.title.replace(/ - YouTube$/, "")
        });
      });
      port.onDisconnect.addListener(function () {
        // A dropped port (page restore, extension reload) would
        // silently disable timestamp sharing; reconnect once.
        setTimeout(connectPort, 1000);
      });
    } catch (e) {
      // No app-side delegate: timestamp sharing is simply unavailable.
    }
  }
  connectPort();
})();
