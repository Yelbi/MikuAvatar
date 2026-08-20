# MikuAvatar

A Hatsune Miku avatar that lives on the screen, on the desktop and on Android. She walks
around, rests, and can be picked up and thrown. Talking and singing are next.

Built from scratch in Kotlin after the Shimeji fork in `~/Shimeji-Desktop` proved the idea on
the desktop; that project remains the reference for how the behaviours should feel.

## Layout

| Module | What it is |
| --- | --- |
| `shared` | The behaviour engine. Plain Kotlin, no UI and no platform APIs, so both apps run the same character. |
| `desktop` | Compose for Desktop. A transparent, always-on-top, sprite-sized window that is moved around the screen. |
| `androidApp` | An overlay `Service` that draws her over other apps, plus a one-screen activity to grant permissions. |

`shared` is a plain Kotlin JVM library rather than a Kotlin Multiplatform module: both targets
are JVM, so KMP would add machinery without adding reach. Converting it later, if an iOS or
native target ever appears, is a contained change.

The overlay is a small window that moves, not a full-screen layer. Touches outside her land on
whatever is underneath with no passthrough flags to get wrong.

## Building and running

```sh
. ./env.sh          # toolchain lives under $HOME; also fixes the noexec /tmp problem

./gradlew :desktop:run              # run on this machine
./gradlew :androidApp:assembleDebug # build the APK
./gradlew :shared:test              # engine tests, no display needed

adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

On Android, open the app once, grant "display over other apps", then press **Mostrar a Miku**.

## The sprites

32x36 pixel-art frames in `desktop/src/main/resources/sprites` and
`androidApp/src/main/assets/sprites`, sliced out of classic four-direction character sheets
(`sprites-src` holds the same frames as the working copy).

Left and right are drawn separately rather than mirrored, so the walk cycle uses the real
artwork for each direction. Every frame shares one canvas and one anchor: the bottom centre of
the cell, where her feet are.

The art is scaled up by a whole number with nearest-neighbour sampling — 4x on the desktop, and
a rounded multiple of the display density on Android. Smoothing it would turn the pixel art to
mush, so both renderers explicitly disable filtering.

`sing_0` and `sing_1` are mouth-open frames, kept aside for talking and singing.

The sprites are third-party artwork, so this repository is private.

## What the engine does

`AvatarEngine.tick()` runs every 40 ms. It advances the current `Behavior`, which either keeps
going or hands over to another one. Behaviours are `Falling`, `Landing`, `Standing`, `Walking`,
`Sitting`, `Cheering`, `Dragged` and `ChasePointer`; `pickIdle` chooses between the idle ones
using the same weighted-random scheme as Shimeji's `Frequency` attribute.

The platform layer supplies an `Environment` — screen bounds, pointer position, and how far the
art is scaled up — and does the drawing. It owns the clock; the engine owns the character.
Speeds and distances are written in sprite pixels and multiplied by that scale, so she moves at
the same apparent pace on a laptop and on a phone.
