// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 AppWizz Kai
//
// Antike for Ladybird: YouTube 広告の早送り・ミュート・自動スキップ
//
// Derived from Antike (Anti-Kenmou) by AppWizz Kai, Apache License 2.0.
// Original sources: extension/src/youtube.js, extension/src/settings.js,
// extension/src/rules/youtube-selectors.js in the Antike repository.
// This file is a single self-contained adaptation for Ladybird: Ladybird has
// no MV3 extension support and no chrome.* APIs, so the extension's separate
// settings/rules modules and its chrome.storage plumbing are inlined and
// replaced by a small settings object (see SETTINGS below). The ad-handling
// logic, the skip-button safety guards, and the support-mode behaviour are
// ported faithfully from the original.
//
// 方針 (Antike 設計書 §4、そのまま継承):
//  - 広告リクエストの遮断・広告要素の削除・広告クリックは一切しない。広告は配信・表示される。
//  - 広告再生中 (#movie_player に .ad-showing 等が付いている間) だけ video.playbackRate を上げ、ミュートする。
//  - 「スキップ」ボタン (プレーヤーのコントロール) が表示されたら押す。広告本体・CTA・リンクは絶対に押さない。
//  - 広告終了後は元の再生速度・ミュート状態に戻す (広告中に利用者が自分で変えた値は上書きしない)。
//  - 応援モード: 設定 supportChannels に入っているチャンネルの動画では、広告に一切触らない
//    (通常速度・音あり・スキップしない)。チャンネルはページ内のチャンネルへのリンクの href から読む。
//    リストが空でないのに広告開始時にチャンネルが分からない場合は、最大 CHANNEL_WAIT_MS だけ判定を待つ。
//
// 設定: 埋め込み側 (Ladybird の UI プロセス / Android シェル) がこのスクリプトより前に
// globalThis.__antikeConfig へ素のオブジェクトで設定を置けば、それが既定値にマージされる。
// 例: globalThis.__antikeConfig = { youtubeAutoSkip: false, supportChannels: ['@example'] };
// 置かなければ下の DEFAULTS で動く。Antike 本家では自動スキップの既定は初回画面で利用者が選ぶ
// (DEFAULTS の値は true)。収益への注意は Documentation/AntikeYouTube.md を参照。
(() => {
  'use strict';
  // 二重読み込みガード: ページの <div id="__antikeYouTube"> では true にならない (DOM clobbering 対策)
  if (globalThis.__antikeYouTube === true) return;
  globalThis.__antikeYouTube = true;

  const isPlainObject = (v) => {
    if (v === null || typeof v !== 'object') return false;
    const p = Object.getPrototypeOf(v);
    return p === Object.prototype || p === null;
  };

  // ---------------------------------------------------------------------------
  // ルール (データのみ)。Antike extension/src/rules/youtube-selectors.js の複製。
  // YouTube の DOM 変更に追随するときは、原則このブロックだけを更新する。
  // 安全上の判定 (スキップボタンだけを押す等) はデータではなくロジック側に固定してある。
  // ---------------------------------------------------------------------------
  const RULES = Object.freeze({
    schema: 1,
    playerSelector: '#movie_player, .html5-video-player',
    videoSelectors: Object.freeze(['video.html5-main-video', 'video']),
    adShowingClasses: Object.freeze(['ad-showing', 'ad-interrupting']),
    skipButtons: Object.freeze([
      'button.ytp-skip-ad-button',
      'button.ytp-ad-skip-button',
      'button.ytp-ad-skip-button-modern',
      '.ytp-ad-skip-button-slot button',
      '.ytp-ad-skip-button-container button'
    ]),
    navigateEvents: Object.freeze(['yt-navigate-finish']),
    channelLinks: Object.freeze([
      'ytd-watch-flexy ytd-watch-metadata ytd-video-owner-renderer a[href]',
      'ytd-watch-flexy #owner ytd-channel-name a[href]',
      'ytd-video-owner-renderer a[href]',
      'ytm-slim-owner-renderer a[href]',
      'ytm-video-owner-renderer a[href]',
      'a.slim-owner-icon-and-title[href]',
      'a.ytp-title-channel-logo[href]'
    ])
  });

  // ---------------------------------------------------------------------------
  // 設定。Antike extension/src/settings.js の DEFAULTS / normalize /
  // normalizeChannel / channelSupported を、YouTube 分だけ抜き出して内蔵したもの。
  // chrome.storage の読み書きは無い (保存は埋め込み側の責務)。
  // ---------------------------------------------------------------------------
  const DEFAULTS = Object.freeze({
    youtubeEnabled: true,   // 機能全体の ON/OFF
    youtubeRate: 16,        // 広告中の再生速度 (1〜16)
    youtubeMute: true,      // 広告中はミュート
    youtubeAutoSkip: true,  // 「スキップ」ボタンが出たら即押下 (広告クリックではない)。本家では初回画面で選択
    supportChannels: [],    // 応援モード: '@handle' (小文字) または チャンネル ID 'UC' + 22 文字
    debug: false
  });

  const clampRate = (r) => {
    const n = Number(r);
    if (!Number.isFinite(n)) return DEFAULTS.youtubeRate;
    return Math.min(16, Math.max(1, n));
  };

  // 応援モードのチャンネル指定を正規化する。受け付ける形:
  //   @handle / https://www.youtube.com/@handle/... → '@handle' (小文字)
  //   UCxxxxxxxxxxxxxxxxxxxxxx / .../channel/UC...  → 'UC...' (そのまま)
  // それ以外 (空・不正) は null
  const normalizeChannel = (v) => {
    let x = String(v == null ? '' : v).trim();
    if (!x) return null;
    try { x = decodeURIComponent(x); } catch (_) { /* そのまま */ }
    let m = x.match(/\/channel\/(UC[A-Za-z0-9_-]{22})(?![A-Za-z0-9_-])/) || x.match(/^(UC[A-Za-z0-9_-]{22})$/);
    if (m) return m[1];
    m = x.match(/(?:^|\/)(@[^\s/?#&]{1,100})/);
    if (m) return m[1].toLowerCase();
    return null;
  };

  const normalizeSettings = (raw) => {
    const s = Object.assign({}, DEFAULTS, isPlainObject(raw) ? raw : {});
    s.supportChannels = [...new Set((Array.isArray(s.supportChannels) ? s.supportChannels : []).map(normalizeChannel).filter(Boolean))];
    s.youtubeRate = clampRate(s.youtubeRate);
    for (const k of ['youtubeEnabled', 'youtubeMute', 'youtubeAutoSkip', 'debug']) s[k] = Boolean(s[k]);
    return s;
  };

  // 応援モードの対象か (channel = { handle: '@x' | null, id: 'UC…' | null })
  const channelSupported = (channel, list) => {
    if (!channel || !Array.isArray(list) || !list.length) return false;
    const h = channel.handle ? normalizeChannel(channel.handle) : null;
    const id = channel.id ? normalizeChannel(channel.id) : null;
    return (!!h && list.includes(h)) || (!!id && list.includes(id));
  };

  let cfg = normalizeSettings(globalThis.__antikeConfig);

  // ---------------------------------------------------------------------------
  // 本体。Antike extension/src/youtube.js の移植 (chrome.storage への
  // 「直近のチャンネル」保存だけは、保存先が無いためメモリ内保持に置き換えた)。
  // ---------------------------------------------------------------------------
  const R = RULES;
  const strList = (v) => (Array.isArray(v) ? v.filter((x) => typeof x === 'string' && x) : []);
  const SKIP_SELECTORS = strList(R.skipButtons);
  const PLAYER_SELECTOR = R.playerSelector;
  const VIDEO_SELECTORS = strList(R.videoSelectors);
  const AD_CLASSES = strList(R.adShowingClasses);
  const NAVIGATE_EVENTS = strList(R.navigateEvents);
  const CHANNEL_LINKS = strList(R.channelLinks);
  const CHANNEL_WAIT_MS = 1500;
  const TICK_MS = 150;
  const SKIP_COOLDOWN_MS = 600;

  let player = null;
  let playerObserver = null;
  let tickTimer = null;
  let lastSkipClick = 0;
  // 広告開始前の状態。null = 広告対応中ではない
  let saved = null; // { video, rate, muted, mutedByUs, rateByUs }
  let adStartedAt = 0;        // 今の広告を最初に検出した時刻 (0 = 広告中でない)
  let lastChannel = null;     // 直近に見たチャンネル (本家では設定画面の「追加」用に保存していたもの)
  const inFrame = (() => { try { return window.top !== window; } catch (_) { return true; } })();

  const log = (...a) => { if (cfg.debug) console.debug('[Antike/YT]', ...a); };

  const isAdShowing = (p) => !!p && AD_CLASSES.some((c) => p.classList.contains(c));
  const safeQuery = (root, sel) => { try { return root.querySelector(sel); } catch (_) { return null; } }; // 不正なセレクタで止まらない
  const getVideo = (p) => {
    if (!p) return null;
    for (const sel of VIDEO_SELECTORS) { const v = safeQuery(p, sel); if (v instanceof HTMLVideoElement) return v; } // データで video 以外を指しても触らない
    return null;
  };

  function isVisible(el) {
    if (!el || !el.isConnected) return false;
    const st = getComputedStyle(el);
    if (st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }

  // 安全装置: スキップボタン以外 (広告リンク、CTA、"広告主のサイトへ" 等) は絶対にクリックしない
  function isSafeSkipButton(el) {
    if (!(el instanceof HTMLButtonElement)) return false;
    if (el.closest('a[href]')) return false;
    if (el.disabled) return false;
    if (el.form && String(el.type || '').toLowerCase() !== 'button') return false; // ページの form を送信・リセットするボタンは押さない
    if (!player || !player.contains(el)) return false;
    const cls = el.className && String(el.className);
    if (!/skip/i.test(cls)) return false;
    return isVisible(el);
  }

  function findSkipButton() {
    for (const sel of SKIP_SELECTORS) {
      const el = safeQuery(player, sel);
      if (el && isSafeSkipButton(el)) return el;
    }
    return null;
  }

  // 再生中の動画のチャンネル ({ handle: '@x' | null, id: 'UC…' | null })。分からなければ null。
  // SPA の非表示ページにも古いリンクが残るため、表示中のリンクを優先する
  function currentChannel() {
    for (const sel of CHANNEL_LINKS) {
      let els = [];
      try { els = Array.from(document.querySelectorAll(sel)); } catch (_) { els = []; }
      const ordered = els.filter(isVisible).concat(els.filter((e) => !isVisible(e)));
      for (const a of ordered) {
        const href = a.getAttribute('href') || '';
        let p = href;
        try { p = new URL(href, location.href).pathname; } catch (_) { /* 相対のまま */ }
        const v = normalizeChannel(p);
        if (!v) continue;
        return v.startsWith('@') ? { handle: v, id: null } : { handle: null, id: v };
      }
    }
    return null;
  }

  function rememberChannel(ch) {
    // 本家は chrome.storage.local に 1 件だけ保存していた。Ladybird 版に保存先は無いので
    // メモリ内に保持するだけ (外部送信はしない。トップフレームの YouTube だけ)。
    if (inFrame || !ch) return;
    lastChannel = ch;
  }

  // 応援モード: 'support' (触らない) / 'wait' (判定待ち) / 'normal'
  function supportState() {
    const list = cfg.supportChannels || [];
    const ch = currentChannel();
    rememberChannel(ch);
    if (!list.length) return 'normal';
    if (ch) return channelSupported(ch, list) ? 'support' : 'normal';
    return Date.now() - adStartedAt < CHANNEL_WAIT_MS ? 'wait' : 'normal';
  }

  function markSupport(on) {
    // 外部送信はしない。ページ内デバッグ・テスト用の属性で、debug 設定のときだけ書く (応援モードの状態をページに見せない)
    if (on && cfg.debug) document.documentElement.setAttribute('data-antike-support', 'on');
    else if (document.documentElement.hasAttribute('data-antike-support')) document.documentElement.removeAttribute('data-antike-support');
  }

  function handleAd() {
    if (!adStartedAt) adStartedAt = Date.now();
    const sup = supportState();
    if (sup !== 'normal') {
      // 応援するチャンネル (または判定待ち): 広告に触らない。既に変えていたら元に戻す
      if (saved) restore();
      markSupport(sup === 'support');
      return;
    }
    markSupport(false);
    const v = getVideo(player);
    if (!v) return;
    if (!saved) {
      saved = { video: v, rate: v.playbackRate || 1, muted: v.muted, mutedByUs: false, rateByUs: false };
      log('ad start; saved', saved.rate, saved.muted);
    } else if (saved.video !== v) {
      saved.video = v; // 動画要素が差し替わった場合も、元の状態 (広告前) は維持する
    }
    if (cfg.youtubeMute && !v.muted) { v.muted = true; saved.mutedByUs = true; }
    if (cfg.youtubeRate > 1 && v.playbackRate !== cfg.youtubeRate) {
      try { v.playbackRate = cfg.youtubeRate; saved.rateByUs = true; } catch (e) { log('rate failed', e); }
    }
    if (cfg.youtubeAutoSkip && Date.now() - lastSkipClick > SKIP_COOLDOWN_MS) {
      const btn = findSkipButton();
      if (btn) { lastSkipClick = Date.now(); log('skip click'); btn.click(); }
    }
  }

  function restore() {
    if (!saved) return;
    const v = getVideo(player) || saved.video;
    if (v) {
      // 広告中にユーザーが自分で速度を変えた場合 (= 我々の値でない) は尊重して上書きしない
      if (saved.rateByUs && v.playbackRate === cfg.youtubeRate) v.playbackRate = saved.rate;
      // 自分がミュートしたなら無条件に戻す。広告中に要素が差し替わったり
      // ページ側が状態を触ったりすると「今ミュート中か」の確認が外れて、
      // 本編が無音のまま残ることがあるため。
      if (saved.mutedByUs) v.muted = saved.muted;
      log('ad end; restored', v.playbackRate, v.muted);
    }
    saved = null;
  }

  function evaluate() {
    if (!player || !player.isConnected) { attachPlayer(); if (!player) return; }
    const active = cfg.youtubeEnabled && isAdShowing(player);
    if (active) {
      handleAd();
      if (!tickTimer) tickTimer = setInterval(evaluate, TICK_MS);
    } else {
      if (tickTimer) { clearInterval(tickTimer); tickTimer = null; }
      adStartedAt = 0;
      if (document.documentElement.hasAttribute('data-antike-support')) markSupport(false);
      restore();
    }
  }

  function attachPlayer() {
    const p = safeQuery(document, PLAYER_SELECTOR);
    if (p === player) return;
    if (playerObserver) playerObserver.disconnect();
    player = p;
    if (!player) return;
    playerObserver = new MutationObserver(evaluate);
    playerObserver.observe(player, { attributes: true, attributeFilter: ['class'] });
    log('player attached');
    evaluate();
  }

  // YouTube は SPA のため、プレーヤーが後から生成・差し替えされる。軽量なポーリングで追従する。
  setInterval(() => {
    if (!player || !player.isConnected) attachPlayer();
    if (!inFrame && cfg.youtubeEnabled) rememberChannel(currentChannel());
  }, 1000);
  for (const ev of NAVIGATE_EVENTS) document.addEventListener(ev, attachPlayer, true);
  document.addEventListener('DOMContentLoaded', attachPlayer);
  attachPlayer();

  // デバッグ用フック (本家の __antikeYTDebug と同等。設定の差し替えは埋め込み側の再注入でも可能)
  globalThis.__antikeYTDebug = {
    evaluate,
    get saved() { return saved; },
    get lastChannel() { return lastChannel; },
    setCfg: (c) => { cfg = normalizeSettings(c); if (!cfg.youtubeEnabled) restore(); evaluate(); }
  };
})();
