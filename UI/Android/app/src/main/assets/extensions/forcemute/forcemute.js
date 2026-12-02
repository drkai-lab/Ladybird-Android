/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

// Ladybird Force Mute: audio ads and sound-carrying videos must never
// make a sound. Every <video>/<audio> element is muted (and volume 0)
// the moment it appears, and any attempt by the page to unmute is
// reverted on the volumechange event. New elements are caught via a
// MutationObserver plus a slow periodic sweep for elements created
// without touching the DOM tree we observe.
(function () {
  "use strict";

  var watched = new WeakSet();

  function muteElement(el) {
    try {
      el.muted = true;
      el.defaultMuted = true;
      if (el.volume !== 0) el.volume = 0;
    } catch (e) {}
  }

  function watch(el) {
    muteElement(el);
    if (watched.has(el)) return;
    watched.add(el);
    el.addEventListener("volumechange", function () {
      if (!el.muted || el.volume !== 0) muteElement(el);
    });
    el.addEventListener("play", function () {
      muteElement(el);
    });
  }

  function scan(root) {
    try {
      var nodes = (root || document).querySelectorAll("video, audio");
      for (var i = 0; i < nodes.length; i++) watch(nodes[i]);
    } catch (e) {}
  }

  new MutationObserver(function (mutations) {
    for (var m = 0; m < mutations.length; m++) {
      var added = mutations[m].addedNodes;
      for (var i = 0; i < added.length; i++) {
        var node = added[i];
        if (node.nodeType !== 1) continue;
        if (node.tagName === "VIDEO" || node.tagName === "AUDIO") {
          watch(node);
        } else if (node.querySelectorAll) {
          scan(node);
        }
      }
    }
  }).observe(document.documentElement, { childList: true, subtree: true });

  window.setInterval(function () {
    scan(document);
  }, 2000);
  scan(document);
})();
