# Ladybird-Android (fork by AppWizz Kai)

The Android app is named **LadyBird−KAI**.

This is AppWizz Kai's fork of Ladybird: a working Android browser built
on the Ladybird codebase. Upstream Ladybird doesn't ship an Android app,
so everything in this section is fork-only. Files written for the fork
are © 2026 AppWizz Kai under the BSD 2-Clause license (see the file
headers); upstream files keep their original notices.

Why it matters: every other Android browser is Chromium, Firefox, or a
reskin of one of them. Ladybird's engine is written from scratch — not
a fork of an existing browser — and this project is the one bringing
it to Android. Today the app renders with GeckoView while the LibWeb
port is finished; the destination is an Android browser that owes
nothing to Google or Apple.

> 日本語: Android のブラウザはどれも Chromium か Firefox か、その
> 衣替えです。Ladybird のエンジンは既存ブラウザの派生ではなく
> ゼロから書かれており、このフォークはそれを Android へ運ぶ唯一の
> プロジェクトです。現在は LibWeb 移植の間 GeckoView で描画して
> いますが、到達点は Google にも Apple にも依存しない Android
> ブラウザです。

> 日本語: 上流の Ladybird には Android アプリがありません。この
> セクションの内容はすべてこのフォーク独自のものです。フォーク側の
> ファイルは © 2026 AppWizz Kai (BSD 2-Clause) です。

## What this fork adds

- **A real Android browser** — GeckoView does the rendering for now,
  while Ladybird's own engine (LibWeb) is being ported in parallel:
  every library and service compiles for Android at this point, and
  the work has moved on to getting it running on a real device.
  (日本語: 暫定エンジンは GeckoView。LibWeb 自体の移植も並行中で、
  全ライブラリとサービスのコンパイルは完了し、実機での実行時統合を
  進めています)
- **uBlock Origin, built in** — the official signed build, on by
  default. It picks regional filter lists by locale, so Japanese ads
  are covered too.
  (日本語: 公式署名済み版を標準搭載。地域別リストの自動選択により
  日本の広告リストにも対処します)
- **Antike, built in** — a small extension I wrote that mutes YouTube
  ads, plays them at 16x, and clicks the player's own Skip button.
  Channels you want to support can be exempted.
  (日本語: YouTube 広告をミュート+16倍速+スキップする自作 OSS 拡張。
  チャンネル単位の支援モード付き)
- **Ad close/skip auto-click** — a built-in extension that spots the
  "close" and "skip" buttons ads make you press by hand, and presses
  them for you.
  (日本語: 手動式の広告閉じるボタンやスキップボタンを検出して
  自動で押す内蔵拡張)
- **Always muted** — web media never makes a sound, audio ads
  included. If a page tries to unmute, it gets muted again.
  (日本語: 音声広告も含め Web メディアは常時ミュート。ページ側が
  解除しても戻します)
- **No back-button traps** — sites that fling you somewhere else the
  moment you go back, or stuff your history with copies of the same
  URL, get stopped. You land where you actually meant to go.
  (日本語: 戻った直後に別ページへ飛ばすサイトや、同じ URL の履歴を
  詰め込むサイトを防止)
- **No forced fullscreen** — pages can't throw you into fullscreen
  from code. The Fullscreen API is disabled in the page, and the
  engine refuses fullscreen requests too.
  (日本語: サイトがコードで勝手に全画面化する機能を無効化)
- **No minimize-only ads** — floating ads that can't be closed, only
  minimized, are detected and removed.
  (日本語: 閉じることができず最小化しかできない追従型フローティング
  広告などを検出して除去)
- **Update notifications** — when a new release lands on GitHub, you
  get a notification; tap it to open the release page. It checks once
  a day, and there's a manual check in the menu.
  (日本語: 新しいリリースが公開されると通知でお知らせ。1日1回確認、
  メニューから手動確認も可能)
- **Hot-updatable components** — the app itself checks a components
  manifest on GitHub once a day and updates the built-in extensions
  and yt-dlp in place, no app update needed. The engine still ships
  inside the app (Android won't let an app swap its own native
  code), so engine updates arrive as app updates.
  (日本語: 内蔵拡張と yt-dlp はアプリ自身が確認して単体で自動更新。
  エンジンは Android の制約でアプリ同梱のためアプリ更新で届きます)
- **Downloads the boring way** — files go through the OS download
  machinery into your Downloads folder and show up in the system
  download manager. No home-grown file manager.
  (日本語: OS 標準の仕組みで Downloads フォルダへ保存し、システムの
  ダウンロードマネージャーに登録・表示)
- **App icon** — a sharp scarlet woodpecker (the brand color), drawn
  as a low-poly dive, with a proper round variant.
  (日本語: ブランドカラーのスカーレットで描いた急降下するローポリ調
  キツツキ。丸アイコン対応)
- **Default browser and sharing** — Android will let you set it as
  your default browser. Links from other apps (VIEW) and shared text
  (SEND) open in a new tab.
  (日本語: デフォルトブラウザとして指定可能。他アプリからのリンク
  表示と共有で新しいタブに開きます)
- **Google sign-in works** — popup sign-in flows (window.open) open
  in a new tab instead of vanishing, so YouTube, Keep and friends can
  sign you in. Cookies persist in the profile.
  (日本語: ポップアップ型サインインを新しいタブで開くよう対応し、
  YouTube や Keep などにログイン可能。Cookie は永続化)
- **Bookmark sharing (YouTube)** — share a link stamped with the
  video's current position (youtu.be?t=…), the same trick as
  YouTube's own "share at current time", sent through the system
  share sheet to whatever SNS app you like.
  (日本語: 視聴中の動画の現在時刻つきリンクを作って、共有シート
  から SNS 等へ送れます)
- **Saved logins** — GeckoView's official Autocomplete API, with
  passwords encrypted under an Android Keystore key. You get a save
  prompt and autofill.
  (日本語: GeckoView 公式 Autocomplete API を使用し、パスワードは
  Android Keystore の鍵で暗号化して保存)
- **Background playback** — a MediaSession-driven foreground service
  keeps YouTube and friends playing with the app in the background.
  (日本語: アプリが裏に回っても再生が続きます)
- **Bottom-bar UI** — no top buttons. Back is a swipe in from the
  left edge, forward from the right. Reloading is pull-to-refresh
  (only from the top quarter of the screen) or Enter on the current
  URL — both bypass the cache.
  (日本語: 戻る=左端から右スワイプ、進む=右端から左スワイプ。
  更新は画面上部 1/4 からの引き下げと URL 欄エンターのみ)
- **Brave-style tabs** — the tab-count button opens a grid switcher.
  (日本語: タブ数ボタンからグリッド式タブ切替)
- **Play queue** — add a video to play next or at the end of the
  queue; when one finishes, the next starts on its own.
  (日本語: 動画をキューの先頭/最後尾に追加でき、再生終了で自動的に
  次へ進みます)
- **Offline music** — save audio with yt-dlp (via youtubedl-android);
  yt-dlp itself updates in place, no app update needed. There's a
  playlist manager, and offline playback runs in the background too.
  (日本語: yt-dlp で音声を保存。yt-dlp 本体はアプリ更新なしに単体で
  更新可能。プレイリストマネージャー付き)

Downloads: see the [Releases](https://github.com/drkai-lab/Ladybird-Android/releases) page.

## Sponsors

LadyBird−KAI is one developer's project. Sponsorship pays for
development time: at $850 a month (about ¥130,000) it becomes my
full-time job. It buys hours, never influence — no feature gating,
no roadmap votes, no sponsored anything in the browser.

- Sponsor on [GitHub Sponsors](https://github.com/sponsors/drkai-lab)
  or [Ko-fi](https://ko-fi.com/drkai)
- Tiers and the sponsor wall live on the
  [official site's sponsors page](https://kai-neko.com/ladybird/sponsors/)

> 日本語: LadyBird−KAI は個人開発のプロジェクトです。月 $850
> （約13万円）のスポンサー収入が集まれば、専従で開発できるように
> なります。支援は [GitHub Sponsors](https://github.com/sponsors/drkai-lab)
> と [Ko-fi](https://ko-fi.com/drkai)、詳細は
> [公式サイトのスポンサーページ](https://kai-neko.com/ladybird/ja/sponsors/)
> にあります。

<!-- SPONSORS:START -->
No sponsors yet — the first name here could be yours.
<!-- SPONSORS:END -->

---

# Ladybird

[Ladybird](https://ladybird.org) is a truly independent web browser, using a novel engine based on web standards.

> [!IMPORTANT]
> Ladybird is alpha software, so some websites won’t work, and it will crash sometimes.
> When that happens, tell us! You can report a broken site from inside the browser.
> After a crash, you can read the crash report and decide whether to send it.
> Our [privacy policy](https://ladybird.org/privacy/) has the details.

## Features

We aim to build a complete, usable browser for the modern web.

Ladybird uses a [multi-process architecture](Documentation/ProcessArchitecture.md) with a main UI process,
WebContent renderer processes, and helper processes for tasks such as networking, image decoding, compositing and media.

Documents from different sites run in separate renderer processes, each sandboxed from the rest of the system.
Image decoding and network connections are done out of process, separately for each site, to be more robust against
malicious content.

At the moment, many core library support components are inherited from SerenityOS:

- LibWeb: Web rendering engine
- LibJS: JavaScript engine
- LibWasm: WebAssembly implementation
- LibCrypto/LibTLS: Cryptography primitives and Transport Layer Security
- LibHTTP: HTTP/1.1 client
- LibGfx: 2D Graphics Library, Image Decoding and Rendering
- LibUnicode: Unicode and locale support
- LibMedia: Audio and video playback
- LibCore: Event loop, OS abstraction layer
- LibIPC: Inter-process communication

## How do I run this?

Download the alpha release for Linux or macOS from [ladybird.org](https://ladybird.org/download/).

To build it yourself, see the [build instructions](Documentation/BuildInstructionsLadybird.md).

Ladybird runs on Linux, macOS, Windows (with WSL2), and many other \*Nixes.

## How do I read the documentation?

Code-related documentation can be found in the [documentation](Documentation/) folder.

## Get in touch and participate!

Join [our Discord server](https://discord.gg/nvfjVJ4Svh) to participate in issue and development discussions.

Please read [Getting involved with Ladybird](Documentation/GettingStartedContributing.md) if you're new to Ladybird and want to help.

Before opening an issue, please see the [issue policy](CONTRIBUTING.md#issue-policy) and the [detailed issue-reporting guidelines](ISSUES.md).

The project participation guidelines can be found in [`CONTRIBUTING.md`](CONTRIBUTING.md).

## License

Ladybird is licensed under a 2-clause BSD license.

