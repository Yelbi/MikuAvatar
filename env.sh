#!/bin/sh
# Toolchain for this project, all installed under $HOME because this machine has no sudo.
# Use it as:  . ./env.sh   (or: source env.sh)
#
# /tmp is mounted noexec here, which breaks any tool that unpacks a native library into it —
# Gradle, the Android CLI and the Skia bindings all do. TMPDIR redirects them somewhere usable.

# Sourced, so $0 is the shell rather than this file: the checkout is taken from where you
# are standing, which is where `. ./env.sh` is meant to be run from.
MIKU_HOME="$PWD"
[ -f "$MIKU_HOME/env.sh" ] || MIKU_HOME="$HOME/MikuAvatar"

export JAVA_HOME="$HOME/.local/opt/jdk-21.0.12.1+1"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export TMPDIR="$MIKU_HOME/.tmp"

# The Gradle daemon takes java.io.tmpdir from here rather than from gradle.properties, which
# is committed and would carry this machine's paths to every other one. TMPDIR alone is not
# enough: the JVM ignores it and defaults java.io.tmpdir to /tmp regardless.
export GRADLE_OPTS="-Dorg.gradle.jvmargs='-Xmx3g -Dfile.encoding=UTF-8 -Djava.io.tmpdir=$TMPDIR'"

# ~/.android ended up owned by root and unreadable, which breaks both the debug keystore and
# adb's device keys. Point the Android tools at a directory this user actually owns.
export ANDROID_USER_HOME="$HOME/.android-user"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/opt/gh_2.97.0_linux_amd64/bin:$PATH"

mkdir -p "$TMPDIR" "$ANDROID_USER_HOME"

echo "java:   $(java -version 2>&1 | head -1)"
echo "adb:    $(adb --version 2>/dev/null | head -1)"
echo "sdk:    $ANDROID_HOME"
