# シンプル音楽

Android 用のシンプルな音楽プレーヤー（Kotlin / Media3 ExoPlayer）。

## 機能
- **Spotify風のダークなUI**：アルバム（ジャケット一覧）/ アーティスト / 曲 のタブ、ミニプレーヤー、全画面の再生画面
- **ジャケット表示**：曲に埋め込まれた画像、またはフォルダ内の cover.jpg / folder.jpg などを自動で使用
- **フォルダ選択**（右上の︙メニュー）：端末内の音楽フォルダを選ぶと、サブフォルダも含めて曲を一覧表示
- **拡張子の設定**：読み込む拡張子をカンマ区切りで自由に変更（既定: `mp3,m4a,aac,flac,wav,ogg,oga,opus,mka,webm,mp4,3gp,amr,mid,midi`）
- **ロック画面・通知での操作**：再生/一時停止・曲送り・曲戻し・シーク
- バックグラウンド再生、イヤホン/Bluetooth ボタン対応、イヤホンを抜くと一時停止
- シャッフル、リピート（全曲 / 1曲）
- ファイルマネージャーなどから「このアプリで開く」で音声ファイルを直接再生

ストレージ権限は不要です（Android のフォルダ選択画面で許可したフォルダだけを読みます）。

## ビルド
Android Studio で開いて実行するか:

```bash
./gradlew assembleDebug
```

APK は `app/build/outputs/apk/debug/` に出力されます。
GitHub に push すると GitHub Actions でもビルドされ、Actions の実行結果ページから `SimpleMusic-debug` として APK をダウンロードできます。

対応: Android 7.0 (API 24) 以上
