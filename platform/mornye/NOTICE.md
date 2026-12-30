# Notice

The lyric parsing and offline romanization in `src/main/kotlin/com/evergreenpro/mornyeprovider/lyrics/`
(`LyricsParser`, `SupplementTags`, `TextRomanizer`, `Korean`, `Kana`, `Cyrillic`, `Indic`, `Pinyin`,
`LyricsRomanization`, `Model`) is a Kotlin port of code from **Mornye**
(https://github.com/mornyeapp/Mornye), licensed under the **LGPL-3.0**, used and adapted with the
permission of its author (Zars). `src/main/resources/romanization/pinyin.bin` is Mornye's pinyin data.
The matching unit tests carry expectations ported from Mornye's own tests.

Those files keep their LGPL-3.0 header. The rest of this module (hooks, tag reading, Lyricon mapping) is
Apache-2.0 like the rest of LyricProvider.
