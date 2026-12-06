# funeCOMP

Android remote for [funeOS](https://github.com/seilent/funeos) on the TempoTec V1, HiBy R1, Sony NW-A105 and Hidizs AP80, over Bluetooth.
Playback, volume, queue, library, settings and EQ from the phone. Artist photos are fetched on the phone and pushed to
the device as the Now Playing backdrop.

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
<img src="images/online-art.png" width="180" alt="Artist art sources">
</p>

## Setup

1. On the device: Settings > System > PHONE APP on, then PAIR PHONE APP.
2. Pair the phone from its Bluetooth settings and confirm the code on both screens.
3. Open funeCOMP: it shows Connection until the device is linked. Pick the device under DEVICE.

Artist art sources (TheAudioDB, fanart.tv with a key, YouTube, Discogs, Wikimedia Commons, Deezer) and lyrics sources (LRCLIB, NetEase) are on by default: Home > Online.

Android 12 or newer.

## Build

Clone with `git clone --recurse-submodules` and set `ANDROID_HOME`: the shared kit is the `kit/` submodule ([funekit](https://github.com/seilent/funekit)).

```
./gradlew assembleRelease
```

Release signing reads `app/keystores/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`);
without it the release APK is unsigned. Last.fm scrobbling reads `app/keystores/lastfm.properties` (`lastfm.key`,
`lastfm.secret`); without it, build with `-PnoLastFm`.

## Issues and Pull Requests

Issues and pull requests are off for now. funeCOMP is still in active development, with bugs and optimization left to do. Bug reports open once development slows down.

## License

GPL-3.0-or-later. Selawik is under the SIL Open Font License 1.1 (`app/src/main/assets/OFL-Selawik.txt`). The kit's CJK
faces: NotoSansHans DemiLight under the Apache License 2.0, NanumGothic Bold and Noto Serif JP under the SIL Open Font
License 1.1, with their texts in `kit/kit/src/main/assets/`.
