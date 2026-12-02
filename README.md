# Ladybird-Android (fork by AppWizz Kai)

The Android app is named **LadyBird−KAI**.

This repository is **AppWizz Kai's fork** of Ladybird: an Android version
of the Ladybird browser. Upstream Ladybird has no Android app; everything
below is unique to this fork. The fork's own files are © 2026 AppWizz Kai
under the BSD 2-Clause license (see the file headers); upstream files keep
their original notices.

## このフォークだけの特徴 (features unique to this fork)

- **Androidアプリ** — GeckoView を暫定エンジンとする実働ブラウザ
  (上流の LibWeb 自体の Android 移植も並行して進行中: 全ライブラリと
  サービスのコンパイルが完了し、実機での実行時統合を進めている)
- **uBlock Origin を標準搭載** — 公式署名済み版をデフォルトで有効化。
  地域別リストの自動選択により日本の広告リストにも対処
- **Antike を標準搭載** — YouTube 広告をミュート+16倍速+スキップする
  自作 OSS 拡張 (チャンネル単位の支援モード付き)
- **広告の「閉じる」「スキップ」を自動クリック** — JS/HTML で出る手動式の
  広告閉じるボタンやスキップボタンを検出して自動で押す内蔵拡張
- **音声は常時ミュート** — 音声広告も音声あり動画も、Webメディアは
  常にミュート (ページ側が解除しても戻す)
- **「戻る」トラップ防止** — 戻った直後に別ページへ飛ばすサイトや、
  同じURLの履歴を詰め込むサイトを防ぐ (本来の遷移先まで一気に
  戻り、直後のスクリプト遷移を拒否)
- **無断フルスクリーン防止** — サイトがコードで勝手に全画面化する
  機能を無効化 (Fullscreen API をページ側で無効化し、エンジン側
  でも全画面要求を拒否)
- **最小化必須広告の禁止** — 閉じることができず最小化しかできない
  追従型フローティング広告などを検出して除去
- **アップデート通知** — 新しいリリースが GitHub に公開されると
  通知で知らせ、タップでリリースページを開く (1日1回確認、
  メニューから手動確認も可能)
- **ダウンロード** — ファイルのダウンロードは OS 標準の仕組みを
  使用 (Downloads フォルダへ保存し、システムのダウンロード
  マネージャーに登録・表示。自前のファイルマネージャーは作らない)
- **アプリアイコン** — ブランドカラーのスカーレットで描いた
  シャープなキツツキ (急降下するローポリ調、丸アイコン対応)
- **デフォルトブラウザ / 共有** — Android のデフォルトブラウザと
  して指定可能。他アプリからのリンク表示 (VIEW) と共有 (SEND) で
  新しいタブに開く
- **Google ログイン** — ポップアップ型のサインイン (window.open)
  を新しいタブで開くよう対応し、YouTube や Keep などの Google
  サービスにログイン可能 (Cookie はプロファイルに永続化)
- **しおり共有 (YouTube)** — 視聴中の動画の現在時刻つきリンク
  (youtu.be?t= 形式、YouTube 本家の「現在時刻を共有」の応用) を
  作って共有シートから SNS 等へ送れる
- **ID/パスワード保存** — GeckoView 公式 Autocomplete API を使用し、
  パスワードは Android Keystore の鍵で暗号化して保存 (保存確認と
  自動入力つき)
- **バックグラウンド再生** — MediaSession API + フォアグラウンド
  サービスで、アプリが裏に回っても YouTube 等の再生が続く
- **下部URLバーUI** — 上部ボタンなし。戻る=左端から右スワイプ、
  進む=右端から左スワイプ。更新はプル・トゥ・リフレッシュと
  URL欄エンターのみ (どちらもキャッシュを使わない)
- **Brave風タブ管理** — タブ数ボタンからグリッド式タブ切替
- **再生キュー** — 動画をキューの先頭 (次に再生) / 最後尾に追加でき、
  再生終了で自動的に次へ進む
- **オフライン音楽** — yt-dlp (youtubedl-android 経由) で音声を保存。
  yt-dlp 本体はアプリ更新なしに単体で更新可能。プレイリスト
  マネージャー付きで、オフライン再生もバックグラウンド対応

Downloads: see the [Releases](https://github.com/drkai-lab/Ladybird-Android/releases) page.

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
