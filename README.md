<p align="center">
  <a href="https://getsoundmesh.pages.dev"><picture><source media="(prefers-reduced-motion: reduce)" srcset="assets/readme/soundmesh-hero-still.svg" /><img src="assets/readme/soundmesh-hero.svg" alt="SoundMesh. Make your phones one speaker. Three phones pulse at the same moment." width="100%" /></picture></a>
</p>

<p align="center">
  SoundMesh plays the music on one Android phone through every phone in the room, at the same moment.<br />
  No account, no server, no extra speaker.
</p>

<p align="center">
  <a href="https://github.com/farazkayan/SoundMesh/releases/latest"><strong>Download for Android</strong></a>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <a href="https://getsoundmesh.pages.dev"><strong>Website</strong></a>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <a href="#build-it-yourself"><strong>Build it</strong></a>
  &nbsp;&nbsp;·&nbsp;&nbsp;
  <a href="CONTRIBUTING.md"><strong>Contribute</strong></a>
</p>

<p align="center">
  <a href="https://github.com/farazkayan/SoundMesh/actions/workflows/flutter-ci.yml"><img src="https://github.com/farazkayan/SoundMesh/actions/workflows/flutter-ci.yml/badge.svg?branch=main" alt="Build status" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/licence-MIT-04211f?labelColor=63d9d6" alt="MIT licence" /></a>
  <img src="https://img.shields.io/badge/Android-7%2B%20to%20join%2C%2010%2B%20to%20share-04211f?labelColor=63d9d6" alt="Android 7 or newer to join, Android 10 or newer to share" />
</p>

## The problem it solves

Sending music to several phones is easy. Making them play it together is not. If each phone plays sound as soon as it arrives, every beat turns into an echo.

<p align="center">
  <picture><source media="(prefers-reduced-motion: reduce)" srcset="assets/readme/soundmesh-sync-still.svg" /><img src="assets/readme/soundmesh-sync.svg" alt="Animation: the same beat on four phones. Played on arrival, the beats spread out. Played at a shared time, they line up." width="100%" /></picture>
</p>

You can [hear the difference on the website](https://getsoundmesh.pages.dev).

## Start a room

<table>
  <tr>
    <td width="33%" align="center"><img src="app/assets/images/create_room.png" alt="Create Room screen" width="220" /></td>
    <td width="33%" align="center"><img src="app/assets/images/qrcode_modal_popup.png" alt="Invite screen with a QR code and room code" width="220" /></td>
    <td width="33%" align="center"><img src="app/assets/images/join_room.png" alt="Join Room screen" width="220" /></td>
  </tr>
  <tr>
    <td valign="top"><strong>Create a room</strong> on the phone that has the music. It becomes the host.</td>
    <td valign="top"><strong>Show the code.</strong> The host displays a QR code and six digits.</td>
    <td valign="top"><strong>Join</strong> from every other phone by scanning or typing the code.</td>
  </tr>
</table>

Then tap **Start Audio Share** on the host and press play in your music app. Phones can join while the music is playing.

| You need | |
|---|---|
| To share music | One phone with Android 10 or newer |
| To join | Android 7 or newer |
| Network | The same Wi-Fi, or one phone's hotspot |
| App version | The same one on every phone |

## How the phones stay together

<p align="center">
  <picture><source media="(prefers-reduced-motion: reduce)" srcset="assets/readme/soundmesh-timing-still.svg" /><img src="assets/readme/soundmesh-timing.svg" alt="Animation: three phones receive the same sound. The one with a slow speaker waits less, and all three are heard 350 ms after capture." width="100%" /></picture>
</p>

1. **Agree on the time.** Each phone compares its clock with the host's over UDP, trusts the quickest replies most, and keeps measuring for the whole session.
2. **Mark the sound.** The host stamps every 20 ms of audio with the moment it was captured.
3. **Aim for the same instant.** Every phone plays that slice 350 ms after its stamp. Android reports when sound really leaves the speaker, so a slower phone simply starts sooner.
4. **Stay there.** Slow clock drift is corrected by adding or removing a few samples. After a dropout, the phone lines itself up again.

> [!NOTE]
> **The host waits its turn too.** While you share, SoundMesh turns the host's media volume to zero and plays the captured sound through the alarm volume, in step with the room. Change it with the volume keys while SoundMesh is open. Both volumes go back when you stop.

## Know before you play

- **Some apps block sharing.** Android lets apps refuse audio capture. Other phones stay silent if yours does.
- **Video looks early.** Sound comes 350 ms after the picture, so SoundMesh suits music better than films.
- **Phones differ.** Speakers, Wi-Fi and Android versions affect how close the match is.
- **Android only.** There is no iPhone version.

To see how close a phone is, tap the sync status inside a room. **Diagnostics** shows its distance from the shared time, live.

## Inside the app

<p align="center">
  <picture><source media="(prefers-reduced-motion: reduce)" srcset="assets/readme/soundmesh-architecture-still.svg" /><img src="assets/readme/soundmesh-architecture.svg" alt="Diagram: the Flutter app talks to native Android code for capture, clock, room and playback, which connects the host with each participant." width="100%" /></picture>
</p>

<details>
<summary><strong>Where to find things</strong></summary>

| Path | What it does |
|---|---|
| `app/lib/` | Flutter screens, room state and session flow |
| `app/pigeons/` | Definition of the bridge between Dart and Kotlin |
| `app/android/…/capture/` | Records the host's music |
| `app/android/…/sync/` | Compares clocks |
| `app/android/…/playback/` | Decides when each slice plays |
| `app/android/…/output/` | Speaker output, host volume, background playback |
| `app/android/…/network/`, `discovery/` | Rooms, reconnecting and room codes |
| `site/` | The website |

Built with Flutter, Riverpod and Kotlin. Audio uses Android's `AudioPlaybackCapture` and `AudioTrack`. Tips use the RevenueCat Test Store.

</details>

## Build it yourself

You need Flutter with Dart 3.12 or newer, and the Android SDK.

```bash
git clone https://github.com/farazkayan/SoundMesh.git
cd SoundMesh/app
flutter pub get
flutter run
```

<details>
<summary><strong>Release build, tests and website</strong></summary>

Run the app commands from `app/`:

```bash
flutter build apk --release   # build/app/outputs/flutter-apk/app-release.apk
flutter analyze
flutter test

# Timing, networking and streaming tests, after one build
cd android && ./gradlew :app:testDebugUnitTest
```

For the website:

```bash
cd site
npm install
npm run dev                   # http://localhost:3000
```

</details>

Automated tests simulate phones with different clocks and speakers, but they can't hear a room. Before trusting a timing change, try it on at least two real phones: join, leave, stop and restart sharing, end the room, then start another.

## Help out

Found a problem? [Open an issue](https://github.com/farazkayan/SoundMesh/issues) with your phone models, Android versions and what you did. For code, start with the [contribution guide](CONTRIBUTING.md).

## Who built it

[**Faraz Kayan**](https://farazkh.dev), co-creator, backend<br />
[**Arifeen Mahin**](https://mahinite.xyz), co-creator, front end

Made for the RevenueCat Shipaton Next Gen challenge. Free to use under the [MIT licence](LICENSE).
