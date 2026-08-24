# Montarla en otra máquina

Todo lo que hace falta está en esta carpeta. Lo que no está es lo que pesa —
Java, los modelos de voz, el reconocedor de voz — y se baja con los scripts de
`scripts/setup/`.

## 1. Java 21

La app se compila con JDK 21. En Arch/CachyOS:

```sh
sudo pacman -S jdk21-openjdk
```

O sin permisos de administrador, descomprimiendo un JDK bajo `~/.local/opt/` y
apuntando `JAVA_HOME` ahí, que es como está montado en la máquina original.

## 2. Su voz

```sh
./scripts/setup/get-piper.sh     # el sintetizador
./scripts/setup/get-voices.sh    # la voz es_MX-claude-high que usa ahora
```

## 3. Su oído

```sh
./scripts/setup/install-stt.sh   # entorno de Python con faster-whisper
```

Baja unos 500 MB entre el entorno y el modelo. Sin esto todo funciona menos el
micrófono.

## 4. Su cerebro

Copia `config.properties.ejemplo` a `~/.config/miku-avatar/config.properties` y
pon tu clave de Ollama:

```sh
mkdir -p ~/.config/miku-avatar
cp config.properties.ejemplo ~/.config/miku-avatar/config.properties
chmod 600 ~/.config/miku-avatar/config.properties
$EDITOR ~/.config/miku-avatar/config.properties
```

**La clave no viaja en esta carpeta a propósito.** Es una credencial y esto
puede acabar en una memoria USB.

## 5. Lo que ella recuerda

En `datos-de-miku/` está lo que sabe de ti, lo que te debe y lo que ha aprendido
de tus horarios. Para que llegue con su memoria puesta:

```sh
mkdir -p ~/.local/share/miku-avatar
cp datos-de-miku/* ~/.local/share/miku-avatar/
```

Si prefieres que empiece de cero, sáltate este paso.

## 6. Sus canciones

No viajan aquí: son tuyas y pesan. Déjalas en `~/.local/share/miku-songs/` y las
encuentra sola.

## 7. Arrancarla

```sh
./miku.sh
```

La primera vez compila, que lleva un par de minutos. A partir de ahí es
instantáneo.

---

## Lo que hay en cada sitio

| Carpeta | Qué es |
| --- | --- |
| `shared/` | Su motor: comportamientos, memoria, cerebro, agenda. Compartido por PC y móvil |
| `desktop/` | La app de escritorio |
| `androidApp/` | La app del móvil |
| `sprites-src/` | Los 107 sprites recortados, y en `hojas/` las láminas de las que salen |
| `scripts/` | El oído (`listen.py`), el tempo, el recortador de sprites y los instaladores |
| `datos-de-miku/` | Su memoria, su agenda y sus rutinas |
| `miku.sh` | Todo se hace desde aquí: arrancar, parar, sincronizar el móvil, probar voces |

Para ver qué más sabe hacer el lanzador:

```sh
./miku.sh --ayuda
```
