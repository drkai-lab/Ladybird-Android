/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird No Fullscreen: pages must not be able to seize the whole
// screen on their own (a classic ad/scam pattern: any tap, or even
// page load, calls requestFullscreen and traps the user in a fake
// player or fake system UI).
//
// Two standards-shaped moves:
// - document.fullscreenEnabled reports false, so well-behaved sites
//   simply don't offer or attempt fullscreen.
// - Element.requestFullscreen (and the webkit-prefixed variant)
//   becomes a no-op returning a rejected promise, like a user denial.
// The app additionally denies any fullscreen that still gets through
// at the GeckoView level (ContentDelegate.onFullScreen).
(function () {
  "use strict";

  function deny() {
    return Promise.reject(
      new DOMException("Fullscreen is disabled by the browser", "NotAllowedError")
    );
  }

  try {
    if (window.Element && Element.prototype) {
      Element.prototype.requestFullscreen = deny;
      if ("webkitRequestFullscreen" in Element.prototype) {
        Element.prototype.webkitRequestFullscreen = deny;
      }
      if ("webkitRequestFullScreen" in Element.prototype) {
        Element.prototype.webkitRequestFullScreen = deny;
      }
    }
  } catch (e) {}

  try {
    Object.defineProperty(document, "fullscreenEnabled", {
      get: function () {
        return false;
      },
      configurable: true
    });
  } catch (e) {}

  try {
    if (document.documentElement && document.documentElement.style) {
      // Some players also try the video-specific path on WebKit-derived
      // engines; harmless to neutralize where present.
      var proto = window.HTMLVideoElement && HTMLVideoElement.prototype;
      if (proto && "webkitEnterFullscreen" in proto) {
        proto.webkitEnterFullscreen = function () {};
      }
    }
  } catch (e) {}
})();
