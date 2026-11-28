# Lumen Player 0.2

## Build without Android Studio (GitHub)
1. Create a GitHub repository and upload the CONTENTS of this folder (including the hidden .github folder).
2. Open the Actions tab, run "Build APK", then download the LumenPlayer-apk artifact.

## Build with Android Studio
Open this folder, let it sync (use Gradle 8.9, JDK 17), then Run on your phone.

## First test (protect your ears)
1. Take headphones off and set the DAC/phone volume low.
2. Plug in the DAC, open the app, play a FLAC file.
3. Open the player screen and read the status line.
   "Bit-perfect requested" means Android accepted the request. Check the DAC's
   sample-rate indicator, if it has one, against the file.
   "Not bit-perfect: ..." gives the reason; audio goes through normal Android output.
4. Volume buttons may not behave as usual in bit-perfect mode.

## Not in this version
DSD, online lyrics search, playlists, folder browsing, gapless playback, saved EQ settings.

## Lyrics
Open Now Playing > Lyrics > Choose .lrc file.
