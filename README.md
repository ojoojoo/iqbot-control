# I-Qbot Control

A modern Android app for the **DeAgostini I-Qbot / I-Droid:01**, the 90-part-work
robot from 2006, plus a full write-up of its Bluetooth protocol.

The robot shipped with a J2ME MIDlet for Nokia phones and a Windows PC remote.
Neither runs on anything you own today. This app talks the same protocol from a
current Android phone, and adds the one thing the original clients never
exposed: **the live camera stream**.

![The app streaming video from the robot](docs/screenshot-video.png)

That picture is the robot's own camera, over Bluetooth, on a phone. As far as I
can tell no released client ever displayed it - the video handler is present in
the 2006 jar, fully implemented, but nothing in either shipped client ever calls
it, and neither manual mentions video.

Its sibling project [**iqbot-bridge**](https://github.com/ojoojoo/iqbot-bridge)
puts the same protocol on a EUR 5 ESP32, which holds the Bluetooth link and
serves a web page instead. That is the only way in for an iPhone, which has no
Bluetooth Classic API at all, and it also runs the robot's own stored C-like
programs from the browser.

## What it does

- **Drive** - forward, backward, gentle and tight arcs, spin, turns of 45, 90,
  135 and 180 degrees, and a measured 50 cm move
- **Head** - pan, tilt and centre
- **Eyes and ears** - all eight LEDs individually, all on, all off, blink
- **Voice** - all 141 built-in phrases and 17 sounds by name, say a number,
  and the two recorded message slots
- **Arms** - momentary up/down on both arms, hold to move, release to stop
- **Body** - stand, sit, chassis motor
- **Camera** - live video at any of the seven sizes the robot supports, auto
  exposure, auto white balance, sight tracking and stills
- **Sonar** - all three ultrasound sensors, sonar power, obstacle avoidance
- **Tool power** - both arm sockets, which is what powers the flashlight tool
- **Navigation lights** - the wheel LEDs
- **Behaviours** - all six, by name
- **LCD** - take control of the chest display and write both rows
- **Programs** - select, compile, run and stop an on-board program
- **Power** - sleep and reset
- **Status** - both batteries as a percentage, temperatures
- **Protocol log** - every chunk sent and received

## Install

Download the APK from [Releases](../../releases) and open it on the phone.
Android will ask you to allow installing from this source.

Requirements:

- Android 8.0 or newer (minSdk 26, targetSdk 34)
- A phone with classic Bluetooth (not BLE-only)
- The robot paired in Android's Bluetooth settings first. The PIN is **0000**
  and the device shows up as `I-Droid01`.

Then open the app, pick the robot from the list and connect. Only one Bluetooth
connection at a time: if the PC remote is connected, the phone cannot be, and
the other way round.

## Build from source

No Gradle, no Android Studio, no third-party dependencies - just the SDK build
tools and a JDK. `build.ps1` runs the whole chain:

```
aapt2 compile -> aapt2 link -> javac -> jar -> d8 -> zipalign -> apksigner
```

```powershell
.\build.ps1
```

You need:

- Android SDK **build-tools 37.0.0** and **platform 34**
- JDK 17 or newer

`build.ps1` generates a local signing keystore on first run if there is not one
already. That keystore is deliberately **not** in this repository: keep yours,
or in-place upgrades over an existing install will fail with a signature
mismatch.

`make-launcher.ps1` regenerates the launcher icons (legacy and adaptive, all
density buckets) from `res/drawable-nodpi/robot.png`.

## The protocol

[PROTOCOL.md](PROTOCOL.md) documents the wire format, the chunk ids, the
register map of all four modules, the video stream and the behaviour bits.

Two things in there are worth knowing before you try your own client:

- The robot **reports 8 bits per pixel in the video header and then streams 16**
  (RGB565). Trust what you asked for, not what it answers, or every frame is
  half a frame.
- The live stream is RGB565 **big-endian**, while the sample image shipped in
  the 2006 jar is little-endian. Decode the wire as big-endian.

## Known limits

- Video tops out at **160x120**. Ask for more and the camera silently clamps.
- Throughput is Bluetooth 2.0 bound: roughly **0.4-0.6 fps** at 160x120, around
  2 fps at 80x60. The bottleneck is the link, not the decoder.
- Head pan and tilt are absolute positions (pan 0-12, tilt 0-4), not steps.
- Six bits of the base behaviour byte and two of the voice behaviour byte are
  still unidentified. The register explorer in the app is there to find them.

## Credits and sources

- **RoboTech srl / DeAgostini**, who wrote the original 2006 clients. The
  protocol here was reconstructed from the unobfuscated bytecode of the phone
  MIDlet and cross-checked against the PC remote.
- **Tim Jackson**, whose *Tim's I-Droid:01 Remote Control* for Windows is the
  reason several registers in this app are correct: tool power, the navigation
  lights, the chassis motor, obstacle avoidance and the full set of behaviour
  bits were all confirmed against his implementation.

No DeAgostini or third-party code, assets or binaries are included in this
repository. The protocol is documented as plain facts: register numbers and
byte layouts. This project is not affiliated with or endorsed by DeAgostini or
RoboTech srl.

## Licence

MIT - see [LICENSE](LICENSE).
