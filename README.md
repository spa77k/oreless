# Oreless

A small Paper plugin that removes overworld ores from configured worlds while preserving normal terrain. Existing-chunk scans are manual and also remove player-placed ores. Back up the world before scanning.

[ダウンロード / Releases](https://github.com/spa77k/oreless/releases) · [不具合報告](https://github.com/spa77k/oreless/issues) · [貢献方法](CONTRIBUTING.md)

> v1.1.0-rc.1はプレリリースです。自動テストに加え、使い捨てワールドでの確認を行ってから利用してください。実Paperサーバーでの手動検証は未完了です。

通常地形を残したまま、指定したワールドの自然生成鉱石を石・深層岩へ置き換えるPaperプラグインです。山・洞窟・バイオームは残ります。既定では`build`だけを対象とし、`resource`や`lobby`は変更しません。

## 動作環境

- ビルド: JDK 21、Maven 3.9系
- コンパイル対象: Paper API `1.21-R0.1-SNAPSHOT`。`api-version`は`1.21`
- 通常環境（Overworld）のワールドが対象です
- Multiverse-Coreは任意です。ワールドを作成する機能はありません
- Folia、Spigot、最新Paper全般への互換性は未確認です。使用するPaperの正確なバージョンで[手動検証](docs/TESTING.md)してください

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

`scan`と`rescan`は、自然生成とプレイヤー設置を区別せず対象鉱石を置換します。元に戻す機能はありません。停止中のワールドをバックアップし、復元方法を確認したうえで、プレイヤーがいない時間に実行してください。チャンク座標の保存ファイルはバックアップではありません。

```text
/oreless preview build
/oreless scan build confirm
/oreless status
/oreless cancel
```

- `preview [world]`: 処理対象の生成済みチャンク数・座標範囲を確認します。鉱石を書き換えません。置換される鉱石の個数は数えません
- `scan <world> confirm`: まだ完了していないワールドをスキャンします。`confirm`なしでは書き換えを開始しません
- `rescan <world> confirm`: 完了済みでも明示的に再スキャンします。再度設置された鉱石も対象になります
- `status [world]`: 現在の実行状況・完了状態を確認します
- `cancel`: 実行中のスキャンを中止します。途中までの変更は残り、完了扱いにはしません

破壊的な処理を開始する`scan`・`rescan`では、常にワールド名と`confirm`が必要です。`preview`は対象が1つだけならワールド名を省略できます。`status`で省略した場合は設定した全ワールドの状態を表示します。全コマンドに`oreless.scan`権限が必要です（既定ではOPのみ）。同時に実行できるスキャンは1件です。

リージョンに記録された座標を取得し、生成完了済みと確認できるチャンクだけを対象にします。生成を無効にして読み込み、読み込めない場合は最大5回再試行します。チャンクを削除・再生成する処理はありません。置換後に残存鉱石を確認し、全対象の処理・検証と状態保存が成功した場合に完了となります。

## 状態と運用上の注意

- 対象一覧は`plugins/Oreless/existing-chunks-<ワールドUUID>.txt`へ保存します。
- 完了状態は`plugins/Oreless/migration-state.yml`にワールドUUIDごとに記録します。設定と状態は別ファイルです。
- 破損したリージョンヘッダーや不正な設定・状態は、黙って完了扱いにせずエラーとして扱います。ログを確認してから再実行してください。
- 既存スキャンは1 tickあたり1チャンクです。ただし、開始前の一覧作成と生成状態確認は同期処理のため、大きなワールドでは開始時に負荷がかかります。
- 中止・停止・失敗時も、途中までの置換は残ります。再実行は対象一覧を作り直して全体を走査します。途中からの再開やロールバックはしません。
- 完了時に確認するのは対象チャンクのメモリ上の状態です。異常終了に対する永続化保証ではありません。完了後も正常停止・再起動して結果を確認してください。
- ワールドを書き換える他のプラグインや生成器との併用は、使い捨てワールドで事前確認してください。

## v1.0.0からの更新

1. サーバーを正常停止し、ワールドと`plugins/Oreless/`をバックアップします。
2. JARを入れ替えて再起動します。既存configに`target-worlds`がなければ、従来どおり`build`を対象にします。
3. 従来の`migration.existing-build-scan-completed`は`build`のみに一度移行します。ほかのワールドを完了扱いにはしません。
4. 既存スキャンには明示的な`confirm`が必要です。`/oreless scan`だけでは開始しません。
5. `status`で状態を確認します。再スキャンしたい場合は状態ファイルを編集せず、バックアップ後に`rescan <world> confirm`を使ってください。

## ビルドと検証

```sh
mvn clean verify
```

生成物: `target/oreless-1.1.0-rc.1.jar`

自動テストはルール・入力検証を確認し、Paperサーバーを起動しません。実ワールドでの動作確認は[テスト手順](docs/TESTING.md)を参照してください。

## 開発・報告

- [貢献方法](CONTRIBUTING.md)
- [テストとリリース前の確認](docs/TESTING.md)
- [セキュリティ報告](SECURITY.md)
- [依存関係・配布物のライセンス](docs/DEPENDENCIES.md)

## ライセンス

[MIT License](LICENSE)。JARにも`META-INF/LICENSE`として含めています。
