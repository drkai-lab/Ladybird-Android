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
  try {
    var port = browser.runtime.connectNative("browser");
    port.onMessage.addListener(function (msg) {
      if (!msg || msg.type !== "getTimestamp") return;
      var video = document.querySelector("video");
      var params = new URLSearchParams(window.location.search);
      port.postMessage({
        type: "timestamp",
        seconds: video ? video.currentTime : -1,
        videoId: params.get("v") || "",
        title: document.title.replace(/ - YouTube$/, "")
      });
    });
  } catch (e) {
    // No app-side delegate: timestamp sharing is simply unavailable.
  }
})();
