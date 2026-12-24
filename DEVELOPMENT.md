# 開発メモ (設計概要)

実装の意図とデータの流れ。使い方は README を参照。

## 構成

Kotlin / View (ViewBinding) の 1 アプリ。`minSdk 26`、`compileSdk`/`targetSdk 34`、JDK 17。
ソースは `app/src/main/java/com/tthhfugapiyo/turnplayer/`。

| ファイル | 役割 |
|----------|------|
| `MainActivity.kt` | 一覧、操作ボタン、再開位置の管理、同期ファイルの取り込み |
| `PlaybackService.kt` | フォアグラウンドサービス。`MediaPlayer`、WakeLock/WifiLock、位置の書き出し |
| `RadioData.kt` | 1 回分。端末内ファイル(`DocumentFile`)かポッドキャストの回 |
| `RssParser.kt` | ポッドキャスト RSS の解析 |
| `SyncFile.kt` | 同期ファイル(JSON)の読み書き |
| `SettingsActivity.kt` | 設定。フォルダと同期ファイルの選択 |
| `MyRecyclerViewAdapter.kt` / `MyViewHolder.kt` | 一覧表示 |

## 一覧

- 設定したフォルダ以下の `m4a` / `mp3` と、RSS の回を 1 つの一覧にして日時の古い順に並べる。
- 端末内ファイルの日時は、パス中の 14 桁(端末のタイムゾーンとして解釈)。無ければ更新時刻。
- RSS の回の日時は `pubDate`。
- 最後まで再生すると、一覧の次の回を先頭から再生する。

## 設定と保存値

| 保存先 | キー | 内容 |
|--------|------|------|
| 既定の SharedPreferences | `directory` / `url` | 音声フォルダ / RSS の URL |
| 〃 | `sync_file` | 同期ファイルの URI(空なら同期しない) |
| 〃 | `use_dnd` / `skip_time` | 音量制御 / スキップ秒数 |
| `PREF_KEY` | `file` | 最後の回(ファイルは URI のパス、RSS は音声 URL) |
| 〃 | `time` | 最後の回の日時。`file` が一覧に無いとき、これより新しい回から始める |
| 〃 | `pos` | 再生位置(ミリ秒) |
| 〃 | `updated` | 位置を記録した時刻(UNIX 秒)。同期の新旧判定に使う |

## 再生と再開

1. 画面を作るとサービスへ bind し、`loadSetting` で一覧を作る。
2. `applySync` で同期ファイルを取り込んでから、`resume` で保存した回を再生する(起動時は自動再生)。
3. `radioPlay` → `PlaybackService.play` → `prepareAsync` → `prepareCompleted` で `pos` にシークして開始する。

設定画面から戻ったときも `loadSetting` を通るので、保存位置から再生し直す。

## 再生位置の同期

[wisper_player](https://github.com/tthogehoge/wisper_player) などと、1 つの JSON ファイルを介して位置を引き継ぐ。
持つのは最後に聴いていた 1 回分だけ。**形式や判定を変えるときは両方のリポジトリを直す。**

```json
{"version":1,"name":"...","key":"20261223180000","pos":123.4,"updated":1798016400.0,"device":"android"}
```

| 項目 | 内容 |
|------|------|
| `name` | ファイル名。RSS の回はタイトル |
| `key` | 14 桁日時。ファイルは名前中の値、RSS は `pubDate` を JST にしたもの。無ければ空 |
| `pos` | 再生位置(秒)。端末内の `pos` はミリ秒なので変換する |
| `updated` | 記録した時刻(UNIX 秒)。新しい方を採用する |
| `device` | 書いた側。参考情報で、判定には使わない |

### 読み込み (`applySync`)

- タイミングは一覧の読み込み後(起動時など)と、再生ボタンを押したとき。
- ファイルの `updated` が端末内の `updated` より新しいときだけ取り込む。
- 回は `name` の一致を優先し、無ければ `key` の一致。一覧に無ければ何もしない。
- 端末の時計がずれていると新旧を誤る。

### 書き出し (`savePosition`)

- 一時停止したとき、再生中にタスクを終了したとき、一覧の最後まで聴き終わったとき(位置 0)。
- 端末内の `pos` と `updated` も同じ値で更新する。別々に時刻を取ると、自分の書き出しを
  「他の端末の更新」と誤認して読み直してしまう。
- ファイル I/O は専用スレッドで行う。タスク終了時だけ最大 3 秒待つ。
- `"wt"` で開いて切り詰める。
- 再生中は 1 秒ごとに端末内の `pos` / `updated` を更新する(同期ファイルには書かない)。
  強制終了されても、古い同期ファイルで巻き戻らないようにするため。

### ファイルの指定

SAF で選択/新規作成し、読み書きの権限を `takePersistableUriPermission` で保持する。
置き場所は問わないが、相手側からも読み書きできる必要がある。

## 既知の制限

- シークや回の切り替えだけでは同期ファイルに書かない。次に一時停止したときに反映される。
- 再生中に OS に強制終了された場合も、同期ファイルには書かれない。
- ポッドキャストは、配信側が広告を差し込むと版の違いで位置がずれることがある。
- フォルダを設定せず RSS だけの場合、設定画面から戻るたびに一覧の回が重複する
  (`loadSetting` が既存の一覧に追加するため)。
