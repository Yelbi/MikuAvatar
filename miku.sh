#!/bin/sh
# Arranca a Miku en el escritorio.
#
# La primera vez compila una distribución con su propio Java dentro, que tarda un poco.
# A partir de ahí arranca al instante, sin Gradle de por medio.
#
#   ./miku.sh              la arranca (en segundo plano)
#   ./miku.sh --front      la arranca dejando la salida en la terminal
#   ./miku.sh --rebuild    recompila y la arranca
#   ./miku.sh --stop       la cierra
#   ./miku.sh --check      prueba su cerebro sin abrirla
#   ./miku.sh --mic        prueba el micrófono y explica lo que oye
#   ./miku.sh --mic-sources  enumera las fuentes de audio
#   ./miku.sh --menu       abre su menú (átalo a una tecla en el compositor)
#   ./miku.sh --chat       abre la ventana de chat
#   ./miku.sh --listen     la pone a escuchar por el micro
#   ./miku.sh --sing       que empiece a cantar
#   ./miku.sh --stop-song  que pare la música
#   ./miku.sh --sit        que se siente y deje de moverse
#   ./miku.sh --roam       que vuelva a moverse
#   ./miku.sh --hush       que deje de hablar sola
#   ./miku.sh --tell "..."  decirle algo sin abrir la ventana
#   ./miku.sh --voice-try   escuchar la misma frase a varios tonos y elegir
#   ./miku.sh --speak      que vuelva a hablar sola
#   ./miku.sh --sync       iguala su memoria y le pasa las canciones al móvil
#   ./miku.sh --songs      dónde poner sus canciones y cuáles tiene
#   ./miku.sh --voice      lista o prueba voces:  --voice <nombre> [tono]
#   ./miku.sh --voice-list [ruta]     recorre el catálogo de voces de piper
#   ./miku.sh --voice-install <ruta>  instala una del catálogo
#   ./miku.sh --status     dice si está corriendo y con qué voz
set -e

HERE="$(cd "$(dirname "$0")" && pwd)"
cd "$HERE"

# El toolchain vive en $HOME porque esta máquina no tiene sudo, y /tmp está montado noexec.
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/opt/jdk-21.0.12.1+1}"
export TMPDIR="$HERE/.tmp"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p "$TMPDIR"

# El demonio de Gradle saca java.io.tmpdir de aquí y no de gradle.properties, que va en el
# repositorio y llevaría las rutas de esta máquina a todas las demás. Con TMPDIR no basta: la
# JVM lo ignora y pone /tmp de todos modos.
export GRADLE_OPTS="${GRADLE_OPTS:--Dorg.gradle.jvmargs='-Xmx3g -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$TMPDIR'}"

APP_DIR="$HERE/desktop/build/compose/binaries/main/app"
CONFIG="$HOME/.config/miku-avatar/config.properties"

# Una ruta tal y como la escribe una persona en el config. El ~ es del shell, no del sistema
# de archivos: nadie lo expande dentro de comillas, ni aquí ni en Java.
expand_home() {
    case "$1" in
        "~") printf '%s\n' "$HOME" ;;
        "~/"*) printf '%s\n' "$HOME/${1#\~/}" ;;
        *) printf '%s\n' "$1" ;;
    esac
}

launcher() {
    # El nombre del binario depende del packageName, así que se busca en vez de fijarlo
    find "$APP_DIR" -maxdepth 3 -type f -perm -u+x -path '*/bin/*' 2>/dev/null | head -1
}

running_pid() {
    pgrep -f 'com.yelbi.miku.desktop.MainKt' 2>/dev/null | head -1
    pgrep -f "$APP_DIR" 2>/dev/null | head -1
}

build() {
    echo "Compilando a Miku (la primera vez tarda; luego arranca al instante)..."
    ./gradlew :desktop:createDistributable --quiet
}

stop() {
    # Por su socket primero: así se cierra ella sola, guardando lo que recuerda, en vez de
    # morir de un kill. Pero comprobando que de verdad se ha ido — una interfaz colgada acepta
    # la conexión, no hace nada con ella, y "Miku cerrada" se convierte en una mentira que
    # luego impide arrancarla otra vez.
    socket_quit

    for _ in 1 2 3 4 5 6; do
        [ -z "$(running_pid)" ] && { echo "Miku cerrada."; return 0; }
        sleep 1
    done

    PID="$(running_pid)"
    if [ -z "$PID" ]; then
        echo "No estaba corriendo."
        return 0
    fi

    echo "No respondió; la cierro a la fuerza." >&2
    kill $PID 2>/dev/null || true
    for _ in 1 2 3; do
        [ -z "$(running_pid)" ] && { echo "Miku cerrada."; return 0; }
        sleep 1
    done

    kill -9 $(running_pid) 2>/dev/null || true
    sleep 1
    echo "Miku cerrada."
}

# Le manda una orden por su socket de control. Sale 1 si no hay nadie escuchando.
#
# La ruta tiene que ser la misma que calcula Remote.socketPath(): sin XDG_RUNTIME_DIR ella
# escucha en ~/.local/share/miku-avatar/, y esto miraba en ~/.cache/, así que --menu, --tell
# y --stop simplemente no le llegaban.
tell_her() {
    python3 - "$1" <<'PY'
import os, socket, sys
runtime = os.environ.get("XDG_RUNTIME_DIR")
path = (os.path.join(runtime, "miku-avatar.sock") if runtime and os.path.isdir(runtime)
        else os.path.expanduser("~/.local/share/miku-avatar/control.sock"))
try:
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(2); s.connect(path); s.sendall(sys.argv[1].encode()); s.close()
except Exception:
    sys.exit("Miku no está corriendo (o no acepta órdenes todavía).")
PY
}

socket_quit() {
    tell_her quit >/dev/null 2>&1 || true
}

case "${1:-}" in
    --stop)
        stop
        exit 0
        ;;

    --voice)
        VOICES="$HOME/.local/share/miku-voices"
        PIPER="$HOME/.local/opt/piper/piper"
        if [ -z "$2" ]; then
            echo "Voces instaladas en $VOICES:"
            for f in "$VOICES"/*.onnx; do
                [ -f "$f" ] || continue
                echo "  $(basename "$f" .onnx)"
            done
            echo
            echo "Pruébala así:  ./miku.sh --voice es_AR-daniela-high 1.15"
            echo "El segundo número es el tono: 1.0 normal, 1.15 más aguda, 0.9 más grave."
            echo "Cuando te guste, ponla en $CONFIG:"
            echo "  voice.model=$VOICES/<nombre>.onnx"
            echo "  voice.pitch=<tono>"
            exit 0
        fi

        MODEL="$VOICES/$2.onnx"
        [ -f "$MODEL" ] || { echo "No existe $MODEL" >&2; exit 1; }
        PITCH="${3:-1.0}"
        OUT="$TMPDIR/miku-preview.wav"

        printf 'Hola, soy Miku. ¿Te gusta cómo sueno con esta voz?\n' \
            | "$PIPER" --model "$MODEL" --output_file "$OUT" 2>/dev/null

        if [ "$PITCH" != "1.0" ] && command -v ffmpeg >/dev/null 2>&1; then
            RATE=$(awk "BEGIN{printf \"%d\", 22050*$PITCH}")
            TEMPO=$(awk "BEGIN{printf \"%.4f\", 1/$PITCH}")
            ffmpeg -y -loglevel error -i "$OUT" \
                -af "asetrate=$RATE,aresample=22050,atempo=$TEMPO" "$TMPDIR/miku-pitched.wav"
            OUT="$TMPDIR/miku-pitched.wav"
        fi

        echo "Reproduciendo $2 con tono $PITCH..."
        pw-play "$OUT" 2>/dev/null || paplay "$OUT" 2>/dev/null || aplay -q "$OUT" 2>/dev/null
        exit 0
        ;;

    --voice-try)
        # Una escalera de tonos con la voz que tenga puesta, para elegir de oído.
        VOICES="$HOME/.local/share/miku-voices"
        PIPER="$HOME/.local/opt/piper/piper"
        MODEL="$(grep '^voice.model' "$CONFIG" 2>/dev/null | cut -d= -f2-)"
        # El config lo escribe una persona, así que puede traer ~ y aquí no lo expande nadie
        MODEL="$(expand_home "$MODEL")"
        [ -n "$2" ] && MODEL="$VOICES/$2.onnx"
        [ -f "$MODEL" ] || { echo "No encuentro la voz: $MODEL" >&2; exit 1; }
        echo "Voz: $(basename "$MODEL" .onnx)"
        FRASE="Hola, soy Miku. ¿Te gusta cómo sueno así?"
        for PITCH in 1.00 1.15 1.25 1.35 1.45; do
            OUT="$TMPDIR/miku-tono-$PITCH.wav"
            # Se estira al sintetizar y se acelera al reproducir: sube el tono sin que
            # hable más rápido, y sin pasar por ffmpeg.
            SCALE=$(awk "BEGIN{printf \"%.4f\", $PITCH}")
            printf '%s\n' "$FRASE" | "$PIPER" --model "$MODEL" --length_scale "$SCALE" \
                --output_file "$OUT" 2>/dev/null
            python3 - "$OUT" "$PITCH" <<'PY'
import sys
b=bytearray(open(sys.argv[1],"rb").read()); k=float(sys.argv[2])
rd=lambda a:int.from_bytes(b[a:a+4],"little")
ch=int.from_bytes(b[22:24],"little"); bits=int.from_bytes(b[34:36],"little")
nuevo=int(rd(24)*k)
b[24:28]=nuevo.to_bytes(4,"little"); b[28:32]=(nuevo*ch*(bits//8)).to_bytes(4,"little")
open(sys.argv[1],"wb").write(bytes(b))
PY
            echo "  tono $PITCH"
            pw-play "$OUT" 2>/dev/null || paplay "$OUT" 2>/dev/null || aplay -q "$OUT" 2>/dev/null
            sleep 0.3
        done
        echo
        echo "El que te guste, ponlo en $CONFIG:"
        echo "  voice.pitch=<el número>"
        exit 0
        ;;

    --tell)
        # Hablarle sin abrir la ventana: útil desde un script o atado a una tecla.
        shift
        [ -n "$1" ] || { echo "Uso: ./miku.sh --tell \"lo que le quieras decir\"" >&2; exit 1; }
        tell_her "di $*"
        exit $?
        ;;

    --menu|--sing|--stop-song|--listen|--chat|--sit|--roam|--hush|--speak)
        # Se lo mandamos a la instancia que ya corre, por su socket de control.
        # Así el compositor puede atarlo a una tecla: él sabe de teclas, ella no.
        case "$1" in
            --menu)       CMD=menu ;;
            --sing)       CMD=sing ;;
            --stop-song)  CMD=stop ;;
            --listen)     CMD=listen ;;
            --chat)       CMD=chat ;;
            --sit)        CMD=sit ;;
            --roam)       CMD=roam ;;
            --hush)       CMD=hush ;;
            --speak)      CMD=speak ;;
        esac
        tell_her "$CMD"
        exit $?
        ;;

    --sync)
        # Ella es un solo personaje en dos pantallas: la memoria se funde en las dos
        # direcciones, y las canciones viajan del portátil al móvil para no guardarlas dos veces.
        ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
        ADB_BIN="$ANDROID_HOME/platform-tools/adb"
        [ -x "$ADB_BIN" ] || { echo "Falta adb en $ADB_BIN" >&2; exit 1; }

        # adb guarda su clave en $HOME/.android, y aquí ese directorio es de root y no se puede
        # leer. Se le da uno propio en vez de dejarlo morir sin explicar por qué.
        ADB_HOME="$HOME"
        if [ ! -w "$HOME/.android" ]; then
            ADB_HOME="$HOME/.adb-home"
            mkdir -p "$ADB_HOME/.android"
        fi
        adb_run() { HOME="$ADB_HOME" ANDROID_HOME="$ANDROID_HOME" "$ADB_BIN" "$@"; }

        DEV=$(adb_run devices | awk 'NR==2 && $2=="device" {print $1}')
        [ -n "$DEV" ] || { echo "El móvil no está conectado. Enciende la depuración inalámbrica." >&2; exit 1; }

        PHONE=/sdcard/Android/data/com.yelbi.miku/files
        MINE="$HOME/.local/share/miku-avatar/memory.json"
        WORK="$TMPDIR/sync"; rm -rf "$WORK"; mkdir -p "$WORK"

        RUNTIME="$JAVA_HOME/bin/java"
        [ -x "$RUNTIME" ] || { echo "No encuentro Java en $JAVA_HOME" >&2; exit 1; }
        [ -d "$APP_DIR/Miku/lib/app" ] || { echo "Compílala una vez con ./miku.sh" >&2; exit 1; }

        # Las dos se paran primero. Una instancia viva guarda su propia versión al salir y
        # pisaría lo que acabamos de fundir — que es exactamente el fallo que esto evita.
        WAS_RUNNING=""
        if [ -n "$(running_pid)" ]; then WAS_RUNNING=1; stop >/dev/null; fi
        adb_run -s "$DEV" shell am force-stop com.yelbi.miku >/dev/null 2>&1 || true

        echo "Memoria…"
        adb_run -s "$DEV" shell run-as com.yelbi.miku cat files/memory.json > "$WORK/phone.json" 2>/dev/null || true
        [ -s "$WORK/phone.json" ] || echo "{}" > "$WORK/phone.json"
        [ -f "$MINE" ] || { mkdir -p "$(dirname "$MINE")"; echo "{}" > "$MINE"; }

        "$RUNTIME" -cp "$APP_DIR/Miku/lib/app/*" com.yelbi.miku.desktop.SyncKt \
            "$MINE" "$WORK/phone.json" "$WORK/merged.json" || exit 1
        cp "$WORK/merged.json" "$MINE"

        # Escrito por la entrada estándar directamente en su carpeta privada: pasar por
        # /sdcard no sirve, porque run-as no puede leer de ahí.
        adb_run -s "$DEV" shell "run-as com.yelbi.miku sh -c 'cat > files/memory.json'" \
            < "$WORK/merged.json" || echo "  (no pude escribir en el móvil)" >&2
        echo "  igualada en los dos"

        echo "Recordatorios…"
        MY_AGENDA="$HOME/.local/share/miku-avatar/agenda.json"
        adb_run -s "$DEV" shell run-as com.yelbi.miku cat files/agenda.json > "$WORK/phone-agenda.json" 2>/dev/null || true
        [ -s "$WORK/phone-agenda.json" ] || echo '{"reminders":[]}' > "$WORK/phone-agenda.json"
        [ -f "$MY_AGENDA" ] || { mkdir -p "$(dirname "$MY_AGENDA")"; echo '{"reminders":[]}' > "$MY_AGENDA"; }

        "$RUNTIME" -cp "$APP_DIR/Miku/lib/app/*" com.yelbi.miku.desktop.SyncKt --agenda \
            "$MY_AGENDA" "$WORK/phone-agenda.json" "$WORK/agenda.json" || exit 1
        cp "$WORK/agenda.json" "$MY_AGENDA"
        adb_run -s "$DEV" shell "run-as com.yelbi.miku sh -c 'cat > files/agenda.json'" \
            < "$WORK/agenda.json" || echo "  (no pude escribir la agenda en el móvil)" >&2
        echo "  la misma en los dos"

        echo "Canciones…"
        SONGS="$HOME/.local/share/miku-songs"
        adb_run -s "$DEV" shell mkdir -p "$PHONE/songs" >/dev/null 2>&1 || true
        THERE=$(adb_run -s "$DEV" shell ls "$PHONE/songs" 2>/dev/null | tr -d '\r' || true)
        sent=0
        for f in "$SONGS"/*; do
            [ -f "$f" ] || continue
            name=$(basename "$f")
            [ "$name" = "LEEME.txt" ] && continue
            if ! printf '%s\n' "$THERE" | grep -qxF "$name"; then
                adb_run -s "$DEV" push "$f" "$PHONE/songs/" >/dev/null 2>&1 && sent=$((sent+1))
            fi
        done
        echo "  $sent archivo(s) nuevos en el móvil"

        [ -n "$WAS_RUNNING" ] && { "$0" >/dev/null 2>&1; echo "Miku otra vez en pantalla."; }
        exit 0
        ;;

    --songs)
        SONGS="$HOME/.local/share/miku-songs"
        mkdir -p "$SONGS"
        echo "Canciones en $SONGS:"
        found=0
        for f in "$SONGS"/*.mp3 "$SONGS"/*.ogg "$SONGS"/*.opus "$SONGS"/*.wav "$SONGS"/*.flac "$SONGS"/*.m4a; do
            [ -f "$f" ] || continue
            echo "  $(basename "$f")"
            found=1
        done
        [ "$found" = 1 ] || echo "  (ninguna todavía; sin canciones se inventa una estrofa)"
        echo
        echo "Copia ahí tus archivos y pídele que cante, por chat o por micro."
        exit 0
        ;;

    --voice-list)
        python3 "$HERE/scripts/voices.py" list "${2:-}"
        exit 0
        ;;

    --voice-install)
        [ -n "$2" ] || { echo "Uso: ./miku.sh --voice-install es/es_MX/claude/high" >&2; exit 1; }
        python3 "$HERE/scripts/voices.py" install "$2"
        exit 0
        ;;

    --mic-sources)
        "$HOME/.local/opt/miku-stt/bin/python" "$HERE/scripts/listen.py" --list-sources
        exit 0
        ;;

    --mic)
        STT="$HOME/.local/opt/miku-stt/bin/python"
        if [ ! -x "$STT" ]; then
            echo "Falta el entorno de voz en $HOME/.local/opt/miku-stt" >&2
            exit 1
        fi
        echo "Habla cuando veas 'escuchando...'"
        "$STT" "$HERE/scripts/listen.py" --diagnose
        exit 0
        ;;

    --check)
        ./gradlew :desktop:brainCheck --quiet ${2:+-Pargs="$2"}
        exit 0
        ;;

    --status)
        if [ -n "$(running_pid)" ]; then
            echo "Miku está corriendo."
        else
            echo "Miku no está corriendo."
        fi
        [ -f "$CONFIG" ] && echo "Configuración: $CONFIG" || echo "Sin configuración: no podrá conversar."
        # El binario no basta: sin el .onnx que dice voice.model se cae a espeak sin avisar
        VOICE_MODEL="$(expand_home "$(grep '^voice.model' "$CONFIG" 2>/dev/null | cut -d= -f2-)")"
        if [ ! -x "$HOME/.local/opt/piper/piper" ]; then
            echo "Voz: espeak-ng (robótica), falta piper"
        elif [ -n "$VOICE_MODEL" ] && [ ! -f "$VOICE_MODEL" ]; then
            echo "Voz: espeak-ng (robótica), no encuentro $VOICE_MODEL"
        else
            echo "Voz: piper"
        fi
        [ -x "$HOME/.local/opt/miku-stt/bin/python" ] && echo "Micrófono: listo" || echo "Micrófono: falta ~/.local/opt/miku-stt"
        exit 0
        ;;

    --rebuild)
        stop
        rm -rf "$APP_DIR"
        build
        ;;

    --help|-h|--ayuda)
        # Toda la cabecera, no las diez primeras líneas: la lista de órdenes llega hasta la 30
        # y se cortaba justo antes de la mitad. Y --ayuda es el nombre que da INSTALAR.md.
        awk 'NR == 1 { next } /^#/ { sub(/^# ?/, ""); print; next } { exit }' "$0"
        exit 0
        ;;
esac

if [ -n "$(running_pid)" ]; then
    echo "Miku ya está en pantalla. Usa ./miku.sh --stop para cerrarla."
    exit 0
fi

BIN="$(launcher)"
if [ -z "$BIN" ]; then
    build
    BIN="$(launcher)"
fi

if [ -z "$BIN" ]; then
    echo "No se pudo construir el ejecutable. Prueba: ./gradlew :desktop:createDistributable" >&2
    exit 1
fi

if [ ! -f "$CONFIG" ]; then
    echo "Aviso: falta $CONFIG, así que no podrá conversar (sí caminará y hablará sola)."
fi

if [ "${1:-}" = "--front" ]; then
    exec "$BIN"
fi

# Desligada de la terminal: es un acompañante, no un proceso que vigilar
setsid "$BIN" >"$TMPDIR/miku.log" 2>&1 < /dev/null &
sleep 1
if [ -n "$(running_pid)" ]; then
    echo "Miku está en pantalla. Clic derecho sobre ella para hablarle."
else
    echo "Arrancó y se cerró enseguida. Mira $TMPDIR/miku.log" >&2
    exit 1
fi
