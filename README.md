# Manga Lens

A floating bubble for Android that translates the Japanese in manga on your screen, in any app or browser, even when the text is part of the image.

## How it works

1. Tap the bubble. The app takes a picture of the screen (Android's screen capture permission).
2. Google ML Kit reads the Japanese text from the picture, on the phone. Vertical, right-to-left speech bubbles are put back in reading order; tiny furigana is skipped.
3. ML Kit translates each speech bubble on the phone (a one-time ~30 MB language pack download, then it works offline).
4. The translation is drawn in a white box over each speech bubble.

Hold the bubble for **auto mode**: when you scroll, the old boxes disappear, and once the page stops moving it translates again.

## Install on an Android phone

1. Open the download link on the phone and download `MangaLens.apk`.
2. Open it. If Android says the browser isn't allowed to install apps, tap **Settings**, turn on **Allow from this source**, and go back.
3. If Play Protect warns about an unknown app, tap **More details → Install anyway**. (It's warning because the app isn't from the Play Store.)
4. Open **Manga Lens**, pick a language, tap **Start the bubble**, and allow:
   - **Display over other apps** (so the bubble can float)
   - **Screen capture** — choose **Entire screen**
5. Open your manga and tap the bubble.

## Building

Every push to `main` builds the app on GitHub Actions and publishes it at
`https://github.com/<owner>/<repo>/releases/download/latest/MangaLens.apk`.

Locally: Android Studio, or `gradle :app:assembleRelease` with the Android SDK installed.

## Known limits (v0.1)

- On-device translation is literal; dialogue can read stiffly. The planned upgrade is an AI translation option for natural, manga-quality English.
- Stylized lettering and sound effects are often missed by the text reader.
- Portrait only for now.
- iPhone can't show a bubble over other apps; an iPhone version would work inside Safari instead.
