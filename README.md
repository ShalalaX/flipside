<p align="center"><img src="docs/guide.png" width="900" alt="Flipside's guide: a cartoon playing in the corner, details beside it, and rows of channels with what's on now and next."></p>

# Flipside

Turn your [Jellyfin](https://jellyfin.org) library into cable TV. Flipside is an Android TV app that deals your shows, movies and music into channels with a program guide. Flip around, land on something halfway through, and stay a while.

**[Download the latest release](https://github.com/ShalalaX/flipside/releases/latest)** (Android TV or Google TV, Android 6 or newer) · [flipside.shalala.io](https://flipside.shalala.io)

This is an unofficial app. It is not made or endorsed by the Jellyfin project.

## Install

1. On your TV, get the free **Downloader** app by AFTVnews from the Play Store.
2. Open it and enter `flipside.shalala.io/apk`.
3. Choose **Install**. The first time, Android asks you to let Downloader install apps. Turn that on, go back and choose **Install** again.

If Google Play Protect says it doesn't recognize the app, choose **More details**, then **Install anyway**. You see this because Flipside isn't in the Play Store. All the code is here to read.

<details>
<summary>Install from a computer instead</summary>

Download `Flipside.apk` from the [latest release](https://github.com/ShalalaX/flipside/releases/latest), turn on USB or wireless debugging on the TV, and run:

```sh
adb install -r Flipside.apk
```

To check that your download is the file published here, put `Flipside.apk` and `Flipside.apk.sha256` in the same folder and run `shasum -a 256 -c Flipside.apk.sha256` there.

</details>

To update, open **Settings > Check for updates**. Flipside checks this page's latest release, downloads it and hands it to Android's installer (the first time, Android asks you to let Flipside install apps). You can also install the new version over the old one by hand. Your sign-in and channels are kept.

## Set it up

1. Open Flipside and choose **Connect to Jellyfin**. It looks for servers on your network, or you can type the address.
2. Sign in with Quick Connect or your password.
3. Press OK on your lineup. The first open reads your library, which can take a minute on a big one.

No server handy? **Try the demo channels** plays public-domain films and shows from the Internet Archive.

## What you get

- **Channels made for you:** kids, genres, decades, studios, actors, marathons, your collections and more. Shows keep regular time slots, short episodes air in blocks, and movies run at 8 PM.
- **Your own channels:** mix any shows, collections, playlists and genres, and choose how they play. A shuffled show plays every episode once before any repeats.
- **A guide you can steer:** press Left to browse by category, or use **Find** to search channels, shows, movies, genres, actors and songs.
- **Music channels from 500 up:** a jukebox plus genres, decades and playlists, mixed like radio with artist spotlights and album sides.
- **Holidays:** Christmas, Halloween, the 4th of July and others get their own music in season, with pictures that move to the beat.
- **A fireplace on channel 500**, by itself or with any music channel playing along.
- **Family controls:** an age limit with a PIN, gentler ratings in the daytime, and a sleep timer.

<p align="center">
  <img src="docs/tree.jpg" width="440" alt="A Christmas tree in the snow, its lights following the song that's playing.">
  <img src="docs/fireplace.jpg" width="440" alt="A real log fire burning in a stone hearth.">
</p>

## Remote

| Button | In the guide | Full screen |
|---|---|---|
| OK | Watch, then full screen | Show or hide details |
| Hold OK | Add to favorites | Add to favorites |
| Up, Down | Move between channels | Change channel |
| Left | Earlier, then browse categories | Last channel |
| Right | Later | Audio, subtitles or picture |
| Numbers | Go to a channel | Go to a channel |

## Your sign-in and your data

- Flipside talks to your Jellyfin server, to the Internet Archive if you add the demo channels, and to GitHub only when you choose **Check for updates**. There is no other server and no tracking.
- Updates are only downloaded over HTTPS from GitHub, and checked against the SHA-256 GitHub publishes for the file before they're installed.
- Your password isn't saved. The sign-in your server gives the app is kept on the TV, encrypted with the TV's own key store. The parental PIN is stored only as a salted hash.
- Watching doesn't change anything on your server. You can turn on **Tell Jellyfin what's playing** in a lineup's settings if you want it to.
- If you use an unencrypted address over the internet, the app warns you before you sign in.

## Good to know

- **It's live.** There's no pause or rewind, like regular TV.
- **It needs a remote.** It isn't made for touchscreens.
- **Jellyfin only.** Plex and Emby aren't supported.
- **Files your TV can't play** are converted by your server, so it needs enough power for that.
- **Age limits hide anything without a rating.** That includes most music, unless you allow it in Settings.
- **Older Android:** it has mostly been tested on recent versions.

## If something goes wrong

- **Playback stops or keeps reconnecting.** Open **Settings > Connection log** to see what happened and when.
- **A holiday channel is missing.** Open **Edit > Music & fireplace** to see how many songs were found. The surest fix is a Jellyfin playlist named after the holiday, such as "Christmas".
- **New music isn't showing.** Use **Check for new music** in the same place. New episodes appear the next time you open the guide.
- **Something shouldn't be on TV.** Put it in a Jellyfin collection named "NoFlipside".

Still stuck? [Open an issue](https://github.com/ShalalaX/flipside/issues) with your Android and Jellyfin versions and what the connection log says. Leave out your server address and sign-in.

## Credits

The log fire is [Valley Forge Yule Log](https://archive.org/details/nps-video-vafo-valley-forge-yule-log) by the National Park Service, in the public domain. Flipside uses [Media3](https://developer.android.com/media/media3), [Jetpack Compose](https://developer.android.com/compose), [OkHttp](https://square.github.io/okhttp) and [Coil](https://coil-kt.github.io/coil); their licenses are in [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt).

Android TV and Google TV are trademarks of Google LLC.
