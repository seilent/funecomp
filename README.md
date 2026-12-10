# funeCOMP

Android remote for [funeOS](https://github.com/seilent/funeos) on the TempoTec V1, HiBy R1 and Sony NW-A105, over
Bluetooth. From the phone, funeCOMP controls playback, the library, settings and EQ on the device.

[Download](https://github.com/seilent/funecomp/releases/latest)
[Release notes](https://github.com/seilent/funecomp/releases)

<p>
<img src="images/nowplaying.png" width="240" alt="Now Playing">
<img src="images/lyrics-open.gif" width="240" alt="Lyrics view">
<img src="images/home.png" width="240" alt="Home">
</p>

<img src="images/lyrics-slide.gif" width="480" alt="Lyrics line change">

<p>
<img src="images/music.png" width="180" alt="Music">
<img src="images/music-pivots.gif" width="180" alt="Music pivots">
<img src="images/settings.png" width="180" alt="Settings">
<img src="images/eq.png" width="180" alt="EQ">
</p>

<p>
<img src="images/autoeq.png" width="180" alt="AutoEQ">
</p>

## Artist Photos

Artist photos are fetched on the phone and pushed to the device as the Now Playing backdrop. They come from
TheAudioDB, fanart.tv, YouTube, Discogs, Wikimedia Commons and Deezer, all on by default: Online > art.

<img src="images/online-art.png" width="180" alt="Artist art sources">

### fanart.tv

fanart.tv runs only with your own fanart.tv key: Online > art > FANART.TV > KEY.

## Lyrics

funeCOMP looks up lyrics on the phone and sends them to the device. LRCLIB and NetEase are on by default: Online >
lyrics.

## Scrobbling

funeCOMP sends the device's plays to Last.fm and ListenBrainz: Online > scrobbling.

## Setup

1. On the device, turn on Settings > system > PHONE APP, then pick PAIR PHONE APP.
2. Open funeCOMP while the device waits to pair. funeCOMP finds the device and asks to pair with it: pick PAIR, then
   confirm the code on both screens. Once paired, funeCOMP links to the device by itself.
3. If funeCOMP does not ask within a minute, tap DEVICE on its connection page and pick the device, or PAIR A DEVICE
   and pick it in the list Android shows.

## Related Projects

- [funeOS](https://github.com/seilent/funeos): the music player firmware funeCOMP connects to
- [funekit](https://github.com/seilent/funekit): the UI kit funeCOMP builds with, as the `kit/` submodule

## Build

Clone with `git clone --recurse-submodules`: the UI kit is the `kit/` submodule
([funekit](https://github.com/seilent/funekit)). Set `ANDROID_HOME` to the Android SDK.

```
./gradlew assembleRelease
```

Release signing reads `app/keystores/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`);
without it the release APK is unsigned. Last.fm scrobbling reads `app/keystores/lastfm.properties` (`lastfm.key`,
`lastfm.secret`). Without that file the release build stops. `-PnoLastFm` builds the release without it, and Last.fm
scrobbling is unavailable in that APK.

## License

GPL-3.0-or-later. Selawik is under the SIL Open Font License 1.1 (`app/src/main/assets/OFL-Selawik.txt`). The kit's CJK
faces: NotoSansHans DemiLight under the Apache License 2.0, NanumGothic Bold and Noto Serif JP under the SIL Open Font
License 1.1, with their texts in `kit/kit/src/main/assets/`. Hipparchus 4.1 and Apache Commons RNG Client API 1.7 are
under the Apache License 2.0, and the MersenneTwister in Hipparchus under BSD-3-Clause, with their notices in
`app/src/main/assets/THIRD_PARTY_NOTICES.txt`.

## Support

- Supported devices: TempoTec V1, HiBy R1 and Sony NW-A105 on funeOS
- Android 12 or newer
- [Release notes](https://github.com/seilent/funecomp/releases)

Issues and pull requests are off for now. funeCOMP is still in active development, with bugs and optimization left to
do. Bug reports open once development slows down.
