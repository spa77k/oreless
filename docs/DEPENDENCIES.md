# 依存関係と配布物

Oreless自身のソースコードは[MIT License](../LICENSE)です。ビルドするJARにも同じライセンスを`META-INF/LICENSE`として含めます。

## 本体の直接依存

- `io.papermc.paper:paper-api:1.21-R0.1-SNAPSHOT`: `provided`スコープ。Paperサーバー側で提供され、OrelessのJARには同梱しません。[Paperのライセンス](https://github.com/PaperMC/Paper/blob/main/LICENSE.md)と各上流プロジェクトの条件はそれぞれの配布物に適用されます。

## テストの直接依存

- `org.junit.jupiter:junit-jupiter:5.11.4`: `test`スコープ。Eclipse Public License 2.0。実行時JARには含めません。[JUnitのライセンス](https://github.com/junit-team/junit5/blob/r5.11.4/LICENSE.md)

`pom.xml`のLog4j API、Commons Lang、Plexus Utilsのバージョン指定は依存解決用の上書きです。これらもOrelessのJARへシェーディングしていません。推移的な依存関係は次のコマンドで確認できます。

```sh
mvn dependency:tree
```

Paperの`SNAPSHOT`依存は解決時点で変わり得るため、ソースだけからの完全なバイト単位の再現性は保証していません。配布時はテストに使ったPaperの版とJARのSHA-256を記録してください。将来依存ライブラリや第三者コードをJARへ含める場合は、そのライセンス・著作権表示・NOTICEの要否を改めて確認してください。
