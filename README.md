<h1 align="center">
  <img src="docs/icon.svg" width="128" alt=""><br>
  FreeKey
</h1>

<p align="center">A permissionless keyboard that learns how you type. The more you use it, the better it writes.<br>Now available for Italian and English.</p>

<p align="center"><a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22org.freekey.keyboard%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ffreekey-keyboard%2Ffreekey%22%2C%22author%22%3A%22Revdep%22%2C%22name%22%3A%22FreeKey%22%7D"><img src="docs/badge_obtainium.png" height="36" alt="Get it on Obtainium"></a></p>

<p align="center">Inspired by SwiftKey and the iOS keyboard:</p>

<p align="center"><img src="docs/family.jpg" width="500" alt=""></p>

It is currently in **beta**, for Android 7 and later; see [Releases](../../releases) for the latest version.

## Features

- **Learning**: learns how you write and how you type.
- **Dictionary**: your personal dictionary, protected by your screen lock. Manage the words used for predictions.
- **Predictions**: corrects the word you type and suggests the next one, in two languages at once.
- **Swipe**: write a word by sliding over its letters.
- **Gestures**: slide on space to move the cursor, hold backspace to delete whole words.
- **Emoji**: suggested while you type, or searched by name.
- **Clipboard**: encrypted history, protected by your screen lock.
- **Autofill**: suggestions from your password manager (Android 11+).
- **Themes**: colours, size, number row.
- **Backup**: settings and dictionary in a password protected file.

## Dictation

Install [FreeKey Dictation](https://github.com/freekey-keyboard/freekey-dictation) and press the microphone above the keys:
you speak, it writes, without Internet. Now available for Italian.

## Privacy

No permissions, no Internet. Nothing is learned in password fields or incognito.

## Build

JDK 17 and Android SDK 35: `./gradlew assembleRelease`. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits

- Words: [OpenSubtitles](https://www.opensubtitles.org) via [OPUS](https://opus.nlpl.eu) (Lison and Tiedemann, 2016)
- Spelling: [LibreOffice dictionaries](https://github.com/LibreOffice/dictionaries)
- Swipes: [FUTO](https://huggingface.co/datasets/futo-org/swipe.futo.org) (MIT)
- Emoji: [Unicode](https://cldr.unicode.org) (Unicode License V3)
- Badge: [Obtainium](https://github.com/ImranR98/Obtainium) (GPL-3.0)

License: [GPL-3.0](LICENSE)
