# Antike for Ladybird — YouTube 広告の早送り・スキップ

Ladybird 本体には YouTube 広告のスキップ／早送り機能は無い（あるのは利用者が
設定するフィルタリスト方式のコンテンツブロッカー `Libraries/LibFetch/ContentBlocker`
だけで、広告の再生体験には触らない）。そこで、利用者自身の別プロジェクト
**Antike（Anti-Kenmou、Apache-2.0、Copyright 2026 AppWizz Kai）** の YouTube 機能を、
Ladybird 向けの組み込みユーザースクリプトとして移植した。

移植物: `Base/res/ladybird/user-scripts/antike-youtube.user.js`
（単一・自己完結。Antike の `extension/src/youtube.js`、`extension/src/settings.js`、
`extension/src/rules/youtube-selectors.js` からの派生）

## 何をするか／しないか

する:

- 広告再生中（`#movie_player` に `ad-showing` / `ad-interrupting` が付いている間）だけ、
  動画をミュートし、`playbackRate` を最大 16 倍まで上げる。
- プレーヤー自身の「スキップ」ボタンが表示されたら押す（自動スキップは設定で切れる。下記の収益の注意参照）。
- 広告が終わったら、元の再生速度・ミュート状態に戻す。広告中に利用者が自分で変えた速度は上書きしない。
- 応援モード: 設定 `supportChannels` に登録したチャンネル（`@handle` / チャンネル ID `UC…` / URL のいずれの形でも指定可）の
  動画では、広告に一切触らない（通常速度・音あり・スキップしない）。リストが空でないのに広告開始時に
  チャンネルが分からない場合は最大 1.5 秒だけ判定を待つ。

しない:

- 広告をブロックしない。広告リクエストの遮断・広告要素の削除は一切しない。広告は配信・再生される。
- 広告本体・CTA・リンクは絶対にクリックしない。押すのはプレーヤー内の「スキップ」ボタンだけで、
  安全装置（ボタン要素であること／リンク内包でないこと／`disabled` でないこと／ページの form を
  送信・リセットするボタンでないこと／プレーヤー内にあること／クラス名に `skip` を含むこと／可視であること）を
  すべて満たしたものだけ。
- 外部への通信はしない。ページへ状態を書くのは `debug` 設定時のデバッグ属性だけ。

## 正直な注意（収益と検証状況）

- **自動スキップはクリエイターの収益を減らす。** スキップ可能な YouTube 広告は、30 秒（30 秒未満の広告は最後まで）
  視聴されないと広告主に課金されず、クリエイターの収益にもならない（Google 広告ヘルプ）。
  自動スキップの結果は手動スキップと同じだが収益は減る。応援したいチャンネルは応援モードを使うこと。
  Antike 本家では自動スキップの既定はインストール直後の画面で利用者が選ぶ。Ladybird 版の暫定既定は
  Antike の `DEFAULTS` に合わせて `true` だが、設定 UI が付いた時点で初回選択に変えるべき項目。
- **早送りした広告が視聴・インプレッションとして数えられるかは未検証。** 16 倍速で流れた広告が
  視聴としてカウントされる保証はない。
- **実環境検証の注意（Antike 本家、2026-10-11）:** 本物の YouTube での確認では、16 倍速・ミュート・
  広告後の復元は動いたが、**自動スキップは効かなかった**（ボタンを押しても広告が終わらず、最後まで
  早送りで再生された）。試行回数が少ないため再確認中、というのが本家の記録。この注意は Ladybird 版にもそのまま当てはまる。

## 設定

Ladybird には拡張機能の `chrome.storage` が無いため、設定は埋め込み側がスクリプト評価前に
`globalThis.__antikeConfig` へ素のオブジェクトで渡す。渡さなければ既定値で動く。

| キー | 既定 | 内容 |
| --- | --- | --- |
| `youtubeEnabled` | `true` | 機能全体の ON/OFF |
| `youtubeRate` | `16` | 広告中の再生速度（1〜16 に丸める） |
| `youtubeMute` | `true` | 広告中はミュート |
| `youtubeAutoSkip` | `true` | 「スキップ」ボタンが出たら押す（上記の収益の注意参照） |
| `supportChannels` | `[]` | 応援モードのチャンネル（`@handle` / `UC…` / URL） |
| `debug` | `false` | コンソールログと `data-antike-support` 属性 |

例: `globalThis.__antikeConfig = { youtubeAutoSkip: false, supportChannels: ['@example'] };`

本家の設定画面にあった「直近のチャンネルを追加」は、保存先（`chrome.storage.local`）が無いため
Ladybird 版ではメモリ内保持（`__antikeYTDebug.lastChannel`）に置き換えてある。

## 統合状況（何が配線済みで、何が未完か）

配線済み:

- スクリプト本体を `Base/res/ladybird/user-scripts/antike-youtube.user.js` に配置し、
  `UI/cmake/ResourceFiles.cmake` の `USER_SCRIPT_RESOURCES` に登録した。ビルド時のリソース複製
  （`ladybird/user-scripts/`）とインストール規則は既存のリソース機構と同じ形で入っている。

未完（正直な現状）:

- **Ladybird にはユーザースクリプト注入機構がまだ無い。** 調査結果:
  - WebUI（`Libraries/LibWebView/WebUI`）は `about:` 内部ページ専用で、通常の Web ページには使えない。
  - 任意 JS の評価経路は存在する: UI プロセスの `WebView::ViewImplementation::run_javascript()`
    → IPC → WebContent の `PageClient::run_javascript()`（ページのメイン世界で ClassicScript として実行）。
    ただしこれは一回ごとの評価で、「URL パターンに一致したらドキュメント開始時に自動で流す」
    登録の仕組みは無い。
  - したがって現時点では、このスクリプトは**リソースとして同梱されるだけで、自動では実行されない**。
- 必要な残りの配線（次の作業）: UI プロセス側で `ViewImplementation` のクライアントコールバック
  `on_top_level_navigation_commit`（または `on_load_start(URL)`）を受け、ホストが `youtube.com` /
  `m.youtube.com` / `www.youtube.com` のときに、インストール済みリソース
  `ladybird/user-scripts/antike-youtube.user.js` を読み、`__antikeConfig` の前置きと一緒に
  `run_javascript()` で評価する。スクリプト側は二重注入ガードを持ち、プレーヤーの出現を
  ポーリング＋ `MutationObserver` で追うため、コミット時点の一回評価で足りる設計にしてある。
  注意: 拡張機能版は isolated world で動いていたが、この経路ではページのメイン世界で動く。
  ページ側から干渉されうるため、本家の DOM clobbering 対策（素のオブジェクト判定・二重読み込みガード）は
  そのまま残してある。
- Android 版では、同じファイルを Android シェルの assets に
  `UI/Android/app/src/main/assets/antike/antike-youtube.user.js` として同梱し、シェル側の
  WebView／エンジン接続時に同等の前置き＋評価を行う想定（`UI/Android` は別作業で構築中のため、
  このブランチではパスだけをここに記す）。

## 検証状況

- JS の構文チェック（`node --check`）のみ実施済み。Ladybird 本体のビルドはこの環境では
  できない（メモリ・Qt 6.10・clang 22 等の要件不足）ため、**Ladybird 上でのコンパイル・実動は未検証**。
  YouTube 実サイトでの動作も未検証（上記の本家 2026-10-11 の記録が唯一の実環境情報）。

## ライセンス・帰属

- Antike 由来のコード: Apache License 2.0、Copyright 2026 AppWizz Kai。
  ライセンス文は `Base/res/ladybird/user-scripts/LICENSE-Apache-2.0.txt`、
  帰属表示は同ディレクトリの `NOTICE-Antike.txt` に同梱した。
- Ladybird 本体は BSD 2-Clause License。Apache-2.0 が適用されるのは Antike 由来の
  ユーザースクリプト部分だけ。
- Antike 本家のうち YouTube 以外の動画広告（`videoads.js` / `video-ad-rules.js`）と
  Cookie 同意バナーの機能は、この移植には含めていない（将来の別作業）。
