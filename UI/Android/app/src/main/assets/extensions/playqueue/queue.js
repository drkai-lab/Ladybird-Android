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
})();
