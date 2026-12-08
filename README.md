# Oreless

A small Paper plugin that removes overworld ores from configured worlds while preserving normal terrain. Existing-chunk scans are manual and also remove player-placed ores. Back up the world before scanning.

[ダウンロード / Releases](https://github.com/spa77k/oreless/releases) · [不具合報告](https://github.com/spa77k/oreless/issues) · [貢献方法](CONTRIBUTING.md)

Orelessは、指定したワールドの鉱石を石・深層岩に置き換えるPaperプラグインです。山・洞窟・バイオームなどの地形はそのまま残ります。既定で対象になるのは`build`ワールドだけで、`resource`や`lobby`など、ほかのワールドは変更しません。

- 新しく生成されるチャンクは、プラグインを入れておくだけで自動で置き換えます。
- すでに生成済みのチャンクは、管理者が`/oreless scan`を実行したときだけ置き換えます。このときはプレイヤーが置いた鉱石も置き換わり、元に戻せません。

## 動作環境

- ビルド: JDK 21、Maven 3.9系
- コンパイル対象: Paper API `1.21-R0.1-SNAPSHOT`。`api-version`は`1.21`
- 動作確認: Paper 26.3（build 273、Java 25）とMultiverse-Core 5.8.2
- 対象にできるのは通常環境（Overworld）のワールドだけです
- Multiverse-Coreは任意です。Oreless自身にワールドを作る機能はありません
- Folia、Spigot、最新Paper全般での動作は保証しません。使うPaperの正確なバージョンで[手動検証](docs/TESTING.md)してください

## 導入

1. [Releases](https://github.com/spa77k/oreless/releases)からJARを取得するか、[ビルドと検証](#ビルドと検証)の手順でビルドします。
2. サーバーを正常に停止し、対象ワールドをバックアップします。
3. JARをPaperサーバーの`plugins/`へ置いて起動します。`/reload`は使わず、サーバーを完全に再起動してください。
4. ログに`<ワールド名>ワールドの新規チャンクから鉱石を除去します。`と出れば、そのワールドの新規チャンクが対象になっています。既存チャンクのスキャンは自動では始まりません。

## 設定

`plugins/Oreless/config.yml`

| キー | 既定値 | 内容 |
|---|---|---|
| `target-worlds` | `[build]` | 鉱石を置き換えるワールド名のリスト。名前は完全一致で、大文字・小文字を区別します。空のリスト`[]`にすると、どのワールドも対象にしません。通常環境でないワールドは書いても対象になりません |

```yaml
target-worlds:
  - build
  - creative
```

設定を変えたら、サーバーを再起動すると反映されます。設定を読み直すコマンドはありません。

## 置き換える鉱石

次の16種類を置き換えます。置き換える種類と置き換え先は変えられません。

| 元のブロック | 置き換え先 |
|---|---|
| 石炭・銅・鉄・金・レッドストーン・エメラルド・ラピスラズリ・ダイヤモンドの鉱石 | 石 |
| 上の8種の深層岩の鉱石 | 深層岩 |

ネザー金鉱石、ネザークォーツ鉱石、古代の残骸、鉱石以外のブロックは対象外です。

## 新しく生成されるチャンク

起動時と、ワールドが読み込まれたとき（`WorldInitEvent`）に、対象ワールドへ`BlockPopulator`（チャンクの生成中にブロックへ手を加える仕組み）を登録します。新しく生成されたチャンクごとに、その16×16の範囲を最下層から最上層まで調べて置き換えます。

生成されたあとにプレイヤーが置いた鉱石は、チャンクを読み込み直しても変わりません。

## 既存チャンクを処理する

`scan`と`rescan`は、自然に生成された鉱石とプレイヤーが置いた鉱石を区別せずに置き換えます。元に戻す機能はありません。サーバーを止めた状態でワールドをバックアップし、プレイヤーがいない時間に実行してください。

```text
/oreless scan build
/oreless scan build confirm
/oreless status
/oreless cancel
```

| コマンド | 内容 |
|---|---|
| `/oreless scan <world>` | 保存済みのチャンク数と、読んだリージョンフォルダーを表示します。鉱石は書き換えません。完了済みのワールドでは、件数の代わりに`rescan`を案内します |
| `/oreless scan <world> confirm` | まだ完了していないワールドをスキャンします。完了済みのワールドでは実行せず、`rescan`を案内します |
| `/oreless rescan <world>` | 完了済みのワールドでも、保存済みのチャンク数を表示します。鉱石は書き換えません |
| `/oreless rescan <world> confirm` | 完了済みかどうかに関係なく、もう一度スキャンします。あとから置かれた鉱石も置き換わります |
| `/oreless status` | `target-worlds`のワールドごとに、実行中（進んだチャンク数と置き換えたブロック数）・完了済み・未完了を表示します。読み込まれていないか通常環境でないワールドは、そのことを表示します |
| `/oreless cancel` | 実行中のスキャンを止めます。途中までの置き換えは残り、完了扱いにはなりません |

- どのコマンドにも`oreless.scan`権限が要ります（既定ではOPだけ）。
- 同時に実行できるスキャンは1つだけです。
- `<world>`には、`target-worlds`にあり、読み込まれている通常環境のワールドを指定します。

### スキャンの進み方

1. リージョンファイル（`region/r.X.Z.mca`）の見出しから、保存済みのチャンクを数えます。Paper 26以降で`region/`がないワールドは、`dimensions/<名前空間>/<キー>/region/`を読みます。表示されるチャンク数には、生成の途中で保存されたチャンクも含まれます。
2. 1 tickに1チャンクずつ処理します。生成の途中で保存されたチャンク（ワールドの端など）は飛ばし、生成済みのチャンクだけを、新しく生成せずに読み込んで置き換えます。飛ばすチャンクも1 tickずつ使うので、保存済みチャンク数と同じ数のtickがかかります。
3. 100チャンクごとに、実行した人へ進み具合を送ります。
4. すべてのチャンクを処理し、ワールドを保存できたときだけ完了として記録します。読み込めないチャンクがあった場合や、スキャン中にワールドが外された場合は、失敗として止まります。

## 状態の記録と注意点

- 完了したワールドは、`plugins/Oreless/state.yml`の`completed-worlds`にワールドのUUIDで記録します。プラグインが`config.yml`を書き換えることはありません。
- スキャンを始める前に、そのワールドを未完了に戻します。中止・サーバー停止・失敗のときも途中までの置き換えは残り、完了扱いにはなりません。
- やり直すと、対象のチャンク全体を最初から調べ直します。途中からの再開やロールバックはしません。
- ワールドを書き換えるほかのプラグインや生成器と一緒に使う場合は、先に使い捨てのワールドで試してください。

## v1.0.0から更新するとき

- 進み具合は`state.yml`に記録します。v1.0.0の`config.yml`にあった`migration`節は読まないので、消してかまいません。
- v1.0.0で完了していたワールドも未完了として扱います。必要なら`/oreless scan <world> confirm`をやり直してください。
- v1.0.0の`preview`は、`confirm`を付けない`/oreless scan <world>`になりました。
- 座標の保存ファイル（`existing-chunks-*.txt`、`existing-build-chunks.txt`）は使わなくなりました。残っていれば消してかまいません。

## ビルドと検証

```sh
mvn clean verify
```

`target/oreless-1.1.1.jar`ができます。実際のワールドでの確かめ方は[テスト手順](docs/TESTING.md)を見てください。

## 開発・報告

- [貢献方法](CONTRIBUTING.md)
- [テストとリリース前の確認](docs/TESTING.md)
- [セキュリティ報告](SECURITY.md)
- [依存関係・配布物のライセンス](docs/DEPENDENCIES.md)

## ライセンス

[MIT License](LICENSE)。JARにも`META-INF/LICENSE`として含めています。
