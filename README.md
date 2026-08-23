# MikuAvatar

A Hatsune Miku avatar that lives on the screen, on the desktop and on Android. She walks
around, rests, and can be picked up and thrown. Talking and singing are next.

Built from scratch in Kotlin after the Shimeji fork in `~/Shimeji-Desktop` proved the idea on
the desktop; that project remains the reference for how the behaviours should feel.

## Layout

| Module | What it is |
| --- | --- |
| `shared` | The behaviour engine that makes her move, plus her brain: the Ollama client, her personality and the conversation. Plain Kotlin, no UI. |
| `desktop` | Compose for Desktop. A transparent, always-on-top, sprite-sized window that is moved around the screen. |
| `androidApp` | An overlay `Service` that draws her over other apps, plus a one-screen activity to grant permissions. |

`shared` is a plain Kotlin JVM library rather than a Kotlin Multiplatform module: both targets
are JVM, so KMP would add machinery without adding reach. Converting it later, if an iOS or
native target ever appears, is a contained change.

The overlay is a small window that moves, not a full-screen layer. Touches outside her land on
whatever is underneath with no passthrough flags to get wrong.

## Building and running

```sh
./miku.sh              # arranca a Miku (compila la primera vez, luego es instantáneo)
./miku.sh --status     # ¿está corriendo? ¿qué voz? ¿hay micrófono?
./miku.sh --stop
./miku.sh --rebuild    # tras cambiar código
./miku.sh --check      # prueba su cerebro sin abrirla
```

`miku.sh` builds a self-contained distribution with its own JRE, so day-to-day starts do not
wait on Gradle. **Run it from your own terminal**: an app launched from a sandboxed process
inherits no access to PipeWire, and she comes up mute and deaf with no error to show for it.

For the rest:

```sh
. ./env.sh          # toolchain lives under $HOME; also fixes the noexec /tmp problem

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

## Talking to her

She is wired to a cloud model through Ollama. You can type to her, speak to her, show her a
picture or hand her a document; she answers in character, in her speech bubble and out loud.

* **Brain** — `MikuBrain` posts to `https://ollama.com/api/chat` with the conversation so far.
  The default model is `gemma4:31b`, chosen because it is multimodal and answers in a couple of
  seconds, which matters when the reply is spoken.
* **Personality** — `Personality.kt`. She is written as Miku rather than as an assistant playing
  her, and is told to keep answers to a sentence or two: they have to fit in a bubble a few
  centimetres wide.
* **Eyes** — images go to the model as base64 alongside the message.
* **Reading** — documents are extracted to text first: `pdftotext` for PDFs, direct for
  anything textual.
* **Talking back** — she listens again as soon as she has finished answering, so a spoken
  conversation does not need a button pressed before every sentence. It waits for her to stop
  first: an open microphone while she is speaking transcribes her own voice back to her. A turn
  that hears nothing ends the exchange rather than holding the microphone open. Switch it off in
  her menu.
* **Ears** — on the desktop, `scripts/listen.py` records spoken turns and transcribes them with
  faster-whisper, running in its own virtualenv at `~/.local/opt/miku-stt`. It starts recording
  when you speak and stops after 0.7 s of silence — short enough to answer as soon as you stop.
  Raise `mic.silence` in the config if it cuts you off mid-pause. On Android it is the system
  recogniser, so there is no model to ship. See [Her name](#her-name) for the always-on part.
* **Voice** — piper, a neural voice, with espeak-ng as the fallback so she is never mute.
  The model lives in `~/.local/share/miku-voices`; swap it by pointing `voice.model` at another
  `.onnx` from [rhasspy/piper-voices](https://huggingface.co/rhasspy/piper-voices).
  `voice.speed` below 1 speaks faster. Android uses its own text-to-speech.
* **Manners** — she goes quiet when something else is playing: no small talk, and answers arrive
  in the bubble without being read out. On the phone she also stops entirely while the screen is
  off, rather than chatting away in a pocket.

### Her name

Say **"hey Miku"** and she answers. Say "hey Miku, canta algo" and she just does it — the name
and the request in one breath, the way you would talk to a person rather than to a button.

It works in two stages, because always-on listening is only affordable if most of it is cheap:

1. The microphone stays open and the level is watched against the room, which costs nothing.
   The noise floor is re-measured continuously from the quiet between sentences, so a fan
   starting up does not deafen her for the rest of the session.
2. Anything that sounds like a sentence goes through a **small** Whisper model — 0.3 s — purely
   to see whether her name is in it. Only if it is does the good model read it properly.

Whisper has never heard of her, and left alone writes her name as "Enlico", "Ejmico" or "En
Mico" — a wake word it cannot spell is a wake word that never fires. It is told who it is
listening to before every transcription, which turns "Enlico" into "Hey Miku", and the match is
on the shape of the word rather than the spelling in case it still wanders. Her name in the
middle of a sentence does not count: talking *about* her is not calling her.

She stops listening while she talks. Her voice comes out of the speakers the microphone is
pointed at, and a wake word she can say herself is a wake word that wakes her up.

**What it costs**, measured on this machine: 1% of one core while nothing is happening, and
about 1.1 GB of memory for the two models. Nothing recorded ever leaves the machine — Whisper
runs locally, and only the sentences that were actually addressed to her reach her brain. Turn
it off in her menu, or set `mic.wake=false`.

What the helper hears goes to `~/.local/share/miku-avatar/ears.log`, which is the place to look
if she wakes when she should not, or does not when she should.

### Settings for the microphone

In `~/.config/miku-avatar/config.properties`:

| Key | Default | What it does |
| --- | --- | --- |
| `mic.wake` | `true` | listen for her name the rest of the time |
| `mic.silence` | `0.7` | seconds of quiet that end a sentence |
| `mic.model` | `base` | the model that reads what she was asked |
| `mic.wakeModel` | `base` | the model that watches for her name |

Transcribing a three-second sentence takes 1.71 s with `small`, 0.46 s with `base` and 0.30 s
with `tiny`. `small` was the default on the grounds that a misheard order is worse than a slow
one, and that was the wrong trade: a second and a quarter is most of the wait between finishing
a sentence and hearing an answer. Set `mic.model=small` if you want the accuracy back.

Both are the same model on purpose. It halves what is held in memory, and a sentence that turns
out to contain her name does not have to be read twice — the model that heard it already was
the good one.

### What she owes you

Ask her to remind you about something and she keeps it: `~/.local/share/miku-avatar/agenda.json`
for herself, and `miku.ics` beside it for everything else. `./miku.sh --sync` now carries the
agenda to the phone along with her memory, so what you asked for on the laptop reaches you in
your pocket — matched by id, with whichever side has already said something winning, so neither
device tells you twice. Point a calendar at that file and her
reminders are in your calendar, day-before alarm included.

She tells you twice — the day before at the same hour, and at the hour itself. One warning at
the moment something is due is not a reminder, it is a notification of a thing you have already
failed to prepare for.

The date comes from the model and the arithmetic is done here, which is the opposite of the
obvious split and the reason it works. Language models are poor at working out what date next
Saturday is and very good at spotting that someone said "Saturday", so the model is handed a
table of the coming week and asked to look it up. Whatever it returns is then checked against
the message: a named weekday anchors the date no matter what came back.

Being reminded on the wrong day is the one failure that makes the whole thing worse than not
having it, so that arithmetic has tests rather than trust.

### What she knows about you

She keeps what you tell her, and also what you merely mention: nobody files "I hate mornings",
they just say it.

What she keeps has two drawers, and the difference is what happens when there is no room. One
is for what will still be true next year — a name, a taste, a job, who is who. The other is for
now: this week's deadline, a cold. When the list is trimmed the second drawer empties and the
first does not, so her name is never what gets dropped to make space for a deadline. Passing
notes also expire on their own after three weeks, because that is roughly how long "this week"
stays interesting.

The notes live in the system prompt, so they survive the conversation being trimmed.

Every half hour or so, when nothing else is happening, she asks you something about yourself.
What she already knows goes into that prompt so she does not ask twice. **Qué sabe de mí…** in
her menu shows the lot.

### What she works out on her own

She already knew the hour and which application had focus, and threw both away every ten
seconds. She keeps a tally now — the day of the week, a three-hour block, the application class
— which turns "¿otra vez picando código?", true of any hour of any day, into something said only
when it is true of *this* hour of *this* day.

It takes about two days of watching before she claims to know anything, and she only mentions
the two cases worth mentioning: this is what you always do at this point of the week, or this
is pointedly not. Nothing here is a window title, same as everywhere else: a tally of
"code-oss on Tuesday evenings" says you have a routine, a tally of what you had open says
rather more.

### Her voice

She speaks through piper, pitched up: piper's Spanish voices are all adults, and no amount of
speed makes an adult sound like Miku.

The settings that sound most like her, measured against a prototype that had already found
them:

```properties
voice.model=~/.local/share/miku-voices/es_MX-claude-high.onnx
voice.pitch=1.2
voice.speed=1.03
```

That lands on a fundamental of about 300 Hz, where the previous voice sat at 220.

The pitch costs nothing. A WAV states its own sample rate, so playing it back faster raises the
pitch, and piper is asked for a correspondingly longer take so the line still lasts as long as
it should. That used to be an ffmpeg process and a second temporary file per sentence, to do
arithmetic on four bytes of a header.

**Every line she says is kept**, under `~/.cache/miku-avatar/voice`, and her fixed ones —
around fifty acknowledgements, greetings and the "¿sí?" when you call her — are recorded in the
background at startup. Most of what she says is one of those, so most of what she says costs
opening a file rather than six hundred milliseconds of piper. Delete the folder and it fills up
again; change the voice or the pitch and the old recordings are simply never looked up.

To find a pitch that sounds like her, listen to a ladder of them:

```sh
./miku.sh --voice-try
```

### Credentials

The Ollama key is **never** in this repository. It is read from `OLLAMA_API_KEY`, or from
`~/.config/miku-avatar/config.properties`:

```properties
ollama.apiKey=...
ollama.model=gemma4:31b
```

Without a key she still walks around and says her canned lines; she just cannot hold a
conversation, and says so.

Check the whole chain without launching her:

```sh
./gradlew :desktop:brainCheck                                  # one message
./gradlew :desktop:brainCheck -Pargs="¿Qué ves?|/ruta/foto.png"  # with a picture
```

## Concerts

Asking her to sing starts a setlist rather than a track: the folder is shuffled, each song is
announced in her bubble, and she carries on to the next after a pause. The request is matched in
the app rather than left to the model, because it has to change what the app *does* — start
audio, run the animation — and not merely what she replies.

* **Choosing** works either way: the menu grows a **Cantar…** list of everything in the folder,
  and asking by name in chat picks that track — accents and capitals optional, and the longer
  title wins when one contains another.
* **Songs** live in `~/.local/share/miku-songs`. Nothing is bundled; her repertoire is a matter
  of taste, and someone else's music is not ours to give away. `./miku.sh --songs` says what she
  has. With the folder empty she improvises a verse instead, so the feature works from the first
  run.
* **Lyrics** come from an `.lrc` beside the track, and appear in the bubble in time with it.
* **Stopping** works by asking — "para la música", "deja de cantar", "basta". A bare "para" does
  not count, since it is far too common a word to treat as a command.
* **Tempo** is measured from the audio by `scripts/tempo.py` — the onset envelope autocorrelated
  over the plausible beat range — and her animation is held to it, so she moves to the song
  rather than at a fixed speed. Playback starts first and the analysis catches up, since a
  couple of silent seconds before the music is the wrong place to spend them.

## Sitting on windows

Drop her gently on the top edge of a window and she hangs off it, only her head and hands over
the rim. Throw her at one and she does not: a fling across the screen sticking to the first
thing it passes would be infuriating rather than charming.

The edges come from `hyprctl`, because on Wayland an application cannot see other windows'
geometry and the compositor is the only thing that can answer. Elsewhere she simply finds no
ledges and keeps to the floor. When the window closes or moves away she drops; when it is
merely nudged she rides along.

## Windows

The engine, the brain, her memory and the drawing are the same everywhere; what differs is
where files belong and which of the things she talks to exist. `Platform` resolves the first,
and where something does not exist she carries on without it rather than failing.

```powershell
.\miku.ps1            # compila la primera vez y la arranca
.\miku.ps1 -Status
.\miku.ps1 -Stop
.\miku.ps1 menu       # órdenes, igual que en Linux
```

**It has to be built on Windows.** `createDistributable` runs jpackage, which only builds for
the machine it runs on, so a Linux build cannot produce a Windows one. Node the JDK 21 and the
repository, then run the script.

| | Windows |
| --- | --- |
| Walking, dragging, sitting, click-through | works — AWT window shaping is cross-platform |
| Conversation, photos, documents, memory | works — nothing platform-specific in them |
| Her voice | works with piper in `%LOCALAPPDATA%\Miku\piper\piper.exe`; espeak-ng if installed |
| Songs | needs `ffplay` or `mpv` on PATH — the JDK has no MP3 decoder |
| Microphone | needs the faster-whisper environment at `%LOCALAPPDATA%\Miku\stt` |
| Perching on windows | Linux only — reading window geometry is `hyprctl` |
| Staying quiet over other audio | Linux only — that check is `pactl` |
| Noticing which app has focus | Linux only, same reason |

Settings live in `%APPDATA%\Miku\config.properties`, and her memory, songs and voices under
`%LOCALAPPDATA%\Miku`.

**Not verified.** It compiles and the platform-specific paths are right, but I have no Windows
machine to run it on — treat the first launch there as a test, not a delivery.

## Reacting to your desktop

She listens to Hyprland's event stream rather than asking it what the windows are doing. That
matters twice over. It used to poll `hyprctl clients` every 700 ms for ever — a subprocess
roughly one and a half times a second to answer a question whose answer usually had not
changed — and polling could only ever tell her where things *are*, never that something just
happened.

* **A window opens on top of her** and she jumps, then steps out from under it. This is the one
  thing on a desktop that happens *to* her, and she used to stand there as if it had not.
* **You focus a window she is standing in front of** and she walks clear of it, out by the
  nearer edge. Not when it fills the screen: there would be nowhere to go.
* **Something goes fullscreen** and she sits down and keeps quiet until it is over, then goes
  back to exactly how she was — including staying quiet if that is how you left her.
* **Her own windows do not count.** The avatar and the chat box opening and closing say nothing
  about your desktop, and reacting to them means reacting to herself.

What she reacted to goes to the log with everything else, so a reaction that fires when it
should not can actually be looked at.

Anything that is not Hyprland simply gets no events, and the rest still works.

## Getting her out of the way

Two switches in her menu, for when she is charming but you are working:

* **Quieta, sin moverse** — she sits and stays where she is. Still draggable: the point is not
  to pin her down but to stop her walking across whatever you are reading. Put her wherever
  suits and she stays there.
* **Callada** — she stops starting conversations. Anything you ask her is still answered:
  being asked not to interrupt is not the same as being asked to shut up. **Callada un rato…**
  does the same with a timer, after which she comes back on her own.

Both work by asking too — "siéntate", "no te muevas", "déjame trabajar", "cállate 30 minutos" —
and from the keyboard with `--sit`, `--roam`, `--hush` and `--speak`.

## Asking her to do things

Anything she can do, she can be asked to do, by voice or in the chat box:

| Ask her | What happens |
| --- | --- |
| "canta algo", "cántame Senbonzakura", "pon música" | she sings, that song if she has it |
| "para de cantar", "quita la música" | the song stops |
| "esta no me gusta", "siguiente" | she skips to the next track |
| "¿qué canciones tienes?" | she says what is in her repertoire |
| "siéntate", "quédate quieta", "no te muevas" | she sits and stays put |
| "ya puedes moverte", "levántate" | she wanders again |
| "cállate", "déjame trabajar 20 minutos" | she stops starting conversations |
| "ya puedes hablar", "ya terminé" | she chatters again |
| "ven aquí", "acércate" | she walks over to the cursor |
| "baila un poco" | she does |
| "repítelo", "¿qué has dicho?" | she says her last line again |

Two things find these. A short list of patterns catches the obvious phrasings without a round
trip, so "cállate" lands instantly. Everything else reaches her brain, which can ask for the
same actions itself by tagging its reply — which is what makes "me estás distrayendo un
montón" or "no me dejas ver la pantalla" work at all. No list of patterns was ever going to
cover the way people actually ask for things.

What an ambiguous order means depends on what she is doing: "para" over music stops the music,
and "para" into the quiet stops her talking.

You can also talk to her from a script, without opening the chat window:

```sh
./miku.sh --tell "cántame algo alegre"
```

## Keeping the two in step

```sh
./miku.sh --sync
```

Merges her memory in both directions and pushes any new songs to the phone, so tracks are kept
in one place. She is one character on two screens: talking to her on the phone should not be a
separate life.

Turns carry the time they were said so the two histories interleave into one story rather than
one overwriting the other; notes are a union, since a note is a fact rather than a moment.
Where she is standing is *not* carried across — a position on a laptop means nothing on a
phone. Both apps are stopped for the merge: a running one saves its own version on the way out
and would overwrite what was just merged.

Her voice will not match exactly. The desktop uses piper and Android uses the system engine;
`voice.pitch` and `voice.speed` apply to both and carry most of who is speaking, but identical
would mean shipping piper on Android, which is a much larger job.

## On the phone

The Android app now carries most of what the desktop does: conversation, photos and documents,
the microphone, concerts and her memory.

* **Songs** go in the app's own `songs` folder — reachable with
  `adb push … /sdcard/Android/data/com.yelbi.miku/files/songs/` or any file manager. `.lrc`
  lyrics work the same as on the desktop, and `MediaPlayer` reports its own position, so they
  follow the music rather than a stopwatch started alongside it.
* **Tempo is not measured there.** The desktop works it out by decoding the whole track, which
  is not a reasonable thing to do to a phone battery, so her singing runs at its default pace.
* **Her memory** lives in the app's private storage and works exactly as on the desktop.
* **The microphone** raises the service's declared type only for the length of a turn.
  Declaring it permanently makes Android refuse to start the service at all unless RECORD_AUDIO
  is already granted — which takes the whole avatar down over a permission she needs only when
  someone talks to her.

## Driving her from the keyboard

A Wayland compositor will not hand a global hotkey to an application, and hers is a focusless
window that never sees a key press anyway. So the compositor does the part it is good at and
the command reaches the running instance over a socket:

```sh
./miku.sh --menu        # su menú, donde esté el cursor
./miku.sh --chat        # la ventana de chat
./miku.sh --listen      # escuchar por el micro
./miku.sh --sing        # que cante
./miku.sh --stop-song   # que pare
```

Bind them in `~/.config/caelestia/hypr-user.lua`:

```lua
hl.bind("SUPER, M", hl.dsp.exec_cmd(os.getenv("HOME") .. "/MikuAvatar/miku.sh --menu"))
hl.bind("SUPER, N", hl.dsp.exec_cmd(os.getenv("HOME") .. "/MikuAvatar/miku.sh --listen"))
```

## What she remembers

`~/.local/share/miku-avatar/memory.json` holds the tail of the conversation, anything she has
been told to keep, and where she was standing. Without it she meets you from scratch on every
launch, which is the single thing that most gives away a program being started rather than
someone who lives there.

Tell her "recuerda que me llamo …" and it is stored here rather than left to the model: a note
she was asked to keep has to survive both the history being trimmed and the app being closed.
Notes go into the system prompt, so they outlast the conversation itself. The file is written
atomically and on the way out, with a periodic save in case the way out is abrupt.

She also notices the hour and which kind of application has focus — only the window class,
never the title, since the class says "a browser" and the title says which page.

## What the engine does

`AvatarEngine.tick()` runs every 40 ms. It advances the current `Behavior`, which either keeps
going or hands over to another one. Behaviours are `Falling`, `Landing`, `Standing`, `Walking`,
`Sitting`, `Cheering`, `Dragged` and `ChasePointer`; `pickIdle` chooses between the idle ones
using the same weighted-random scheme as Shimeji's `Frequency` attribute.

The platform layer supplies an `Environment` — screen bounds, pointer position, and how far the
art is scaled up — and does the drawing. It owns the clock; the engine owns the character.
Speeds and distances are written in sprite pixels and multiplied by that scale, so she moves at
the same apparent pace on a laptop and on a phone.
