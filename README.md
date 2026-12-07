# Oreless

A small Paper plugin that removes overworld ores from configured worlds while preserving normal terrain. Existing-chunk scans are manual and also remove player-placed ores. Back up the world before scanning.

[ダウンロード / Releases](https://github.com/spa77k/oreless/releases) · [不具合報告](https://github.com/spa77k/oreless/issues) · [貢献方法](CONTRIBUTING.md)

通常地形を残したまま、指定したワールドの自然生成鉱石を石・深層岩へ置き換えるPaperプラグインです。山・洞窟・バイオームは残ります。既定では`build`だけを対象とし、`resource`や`lobby`は変更しません。

## 動作環境

- ビルド: JDK 21、Maven 3.9系
- コンパイル対象: Paper API `1.21-R0.1-SNAPSHOT`。`api-version`は`1.21`
- 動作確認: Paper 26.3（build 273、Java 25）とMultiverse-Core 5.8.2
- 通常環境（Overworld）のワールドが対象です
- Multiverse-Coreは任意です。ワールドを作成する機能はありません
- Folia、Spigot、最新Paper全般での動作は保証しません。使用するPaperの正確なバージョンで[手動検証](docs/TESTING.md)してください

## 導入

1. [Releases](https://github.com/spa77k/oreless/releases)からJARを取得するか、下記の手順でビルドします。
2. サーバーを正常停止し、対象ワールドをバックアップします。
3. JARをPaperサーバーの`plugins/`へ配置して起動します。`/reload`ではなく完全な再起動を使ってください。
4. ログでプラグインの読み込みを確認します。既存チャンクのスキャンは自動で始まりません。

## 対象ワールドの設定

`plugins/Oreless/config.yml`でワールド名を指定し、サーバーを再起動します。名前は完全一致・大文字小文字を区別します。空のリスト`[]`にすると全ワールドを対象外にします。

```yaml
target-worlds:
  - build
  - creative
```

設定したワールドの`WorldInitEvent`と起動時に`BlockPopulator`を登録します。新規生成チャンクでは中央16×16の全高度を走査し、次の16種類を置換します。

- 石側の石炭・銅・鉄・金・レッドストーン・エメラルド・ラピスラズリ・ダイヤモンド鉱石 → 石
- 上記8種の深層岩の鉱石 → 深層岩

ネザー金鉱石、ネザークォーツ鉱石、古代の残骸、鉱石以外のブロックは対象外です。置換する種類・置換先の設定機能はありません。新規生成後にプレイヤーが設置した鉱石は、通常のチャンク読み込みでは変更しません。

## 既存チャンクを処理する

`scan`と`rescan`は、自然生成とプレイヤー設置を区別せず対象鉱石を置換します。元に戻す機能はありません。停止中のワールドをバックアップし、プレイヤーがいない時間に実行してください。

```text
/oreless scan build
/oreless scan build confirm
/oreless status
/oreless cancel
```

- `scan <world>`: リージョンファイルに保存されているチャンク数を表示します。鉱石は書き換えません
- `scan <world> confirm`: まだ完了していないワールドをスキャンします
- `rescan <world> confirm`: 完了済みのワールドをもう一度スキャンします。あとから設置された鉱石も対象になります
- `status`: 設定したワールドごとに、実行中・完了済み・未完了を表示します
- `cancel`: 実行中のスキャンを中止します。途中までの変更は残り、完了扱いにはしません

全コマンドに`oreless.scan`権限が必要です（既定ではOPのみ）。同時に実行できるスキャンは1件です。

リージョンファイル（`region/r.X.Z.mca`、Paper 26以降は`dimensions/<名前空間>/<キー>/region/`）の見出しから保存済みのチャンクを数え、1 tickに1チャンクずつ処理します。生成途中で保存されたチャンク（ワールドの端など）は飛ばし、生成済みのチャンクだけを生成せずに読み込んで置換します。読み込めないチャンクがあればスキャンを失敗として止めます。全チャンクを処理してワールドを保存できたときだけ完了になります。

## 状態と運用上の注意

- 完了したワールドは`plugins/Oreless/state.yml`にワールドUUIDで記録します。プラグインは`config.yml`を書き換えません。
- 中止・停止・失敗時も、途中までの置換は残ります。再実行は対象全体を走査し直します。途中からの再開やロールバックはしません。
- 生成途中のチャンクも1 tickに1チャンクずつ確かめるため、保存済みチャンク数ぶんのtickがかかります。
- ワールドを書き換える他のプラグインや生成器との併用は、使い捨てワールドで事前に確認してください。

## v1.1.0からの更新

- 開始前のチャンクの確認を、ワールドではなくリージョンファイルの見出しから読むようにしました。v1.1.0では大きなワールドで開始時にメインスレッドが止まり、Watchdogの警告が出ていました。
- 生成途中で保存されたチャンクを、失敗にせず飛ばすようにしました。`scan <world>`と`status`のチャンク数は、生成途中のものも含む保存済みチャンク数になります。

## v1.0.0からの更新

- 進み具合は`config.yml`の`migration`節ではなく`state.yml`に記録します。v1.0.0の`migration`節は読まないので、消してかまいません。v1.0.0で完了していたワールドも未完了として扱うため、必要なら`scan <world> confirm`をやり直してください。
- `preview`は`scan <world>`（`confirm`なし）に統合しました。
- 座標の保存ファイル（`existing-chunks-*.txt`、`existing-build-chunks.txt`）は作らなくなりました。残っていれば消してかまいません。

## ビルドと検証

```sh
mvn clean verify
```

生成物: `target/oreless-1.1.1.jar`

実ワールドでの動作確認は[テスト手順](docs/TESTING.md)を参照してください。

## 開発・報告

- [貢献方法](CONTRIBUTING.md)
- [テストとリリース前の確認](docs/TESTING.md)
- [セキュリティ報告](SECURITY.md)
- [依存関係・配布物のライセンス](docs/DEPENDENCIES.md)

## ライセンス

[MIT License](LICENSE)。JARにも`META-INF/LICENSE`として含めています。
