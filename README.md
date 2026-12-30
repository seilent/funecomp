# funeCOMP

Android remote for [funeOS](https://github.com/seilent/funeos) on the TempoTec V1, the HiBy R1, the HiBy M500, the Sony
NW-A105 and the Sony NW-A30, NW-A40 and NW-A50 series, over Bluetooth. From the phone, funeCOMP controls playback, the
library, settings and EQ on the device.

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

Lyrics are looked up on the phone and sent to the device. LRCLIB, NetEase, lrc.red, LyricsPlus and Unison are on by
default: Online > lyrics. Word synced lyrics are picked over lyrics synced line by line.

## Scrobbling

funeCOMP sends the device's plays to Last.fm and ListenBrainz: Online > scrobbling.

## Setup

1. On the device, turn on Settings > system > PHONE APP, then pick PAIR PHONE APP.
2. Open funeCOMP while the device waits to pair. funeCOMP finds the device and asks to pair with it: pick PAIR, then
   confirm the code on both screens. Once paired, funeCOMP links to the device by itself.
3. If funeCOMP does not ask within a minute, tap DAP on its connection page and pick the device, or PAIR A DAP and
   pick it in the list Android shows.

## Related Projects

- [funeOS](https://github.com/seilent/funeos): the music player firmware funeCOMP connects to
- [funeKIT](https://github.com/seilent/funekit): the UI kit funeCOMP builds with, as the `kit/` submodule

## Build

Clone with `git clone --recurse-submodules`: the UI kit is the `kit/` submodule
([funeKIT](https://github.com/seilent/funekit)). Set `ANDROID_HOME` to the Android SDK.

```
./gradlew assembleRelease
```

Release signing reads `app/keystores/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`);
without it the release APK is unsigned. Last.fm scrobbling reads `app/keystores/lastfm.properties` (`lastfm.key`,
`lastfm.secret`). Without that file the release build stops. `-PnoLastFm` builds the release without it, and Last.fm
scrobbling is unavailable in that APK.

## License

GPL-3.0-or-later. `app/src/main/assets/THIRD_PARTY_NOTICES.txt` lists the libraries and fonts the APK carries, with
their licenses and notices.

## Support

- Supported devices: TempoTec V1, HiBy R1 and Sony NW-A105 on funeOS, the Sony NW-A30, NW-A40 and NW-A50 series on
  funeOS v0.6.0.5 and later, and the HiBy M500 on funeOS v0.6.2 and later
- Android 12 or newer
- [Release notes](https://github.com/seilent/funecomp/releases)

Issues and pull requests are off for now. funeCOMP is still in active development, with bugs and optimization left to
do. Bug reports open once development slows down.

## Support Me

fune is a hobby project that I work on in my free time. Any support is greatly appreciated! Every donation goes toward
buying more DAPs for my GAS, I mean more device support.

[Support me on Ko-fi](https://ko-fi.com/seilent)
