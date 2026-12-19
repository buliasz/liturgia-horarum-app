#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Liturgia Horarum Android Emulator Runner Script
# Builds the Android app and launches it on a running emulator, starting an AVD (default Small_Phone)
# without prompting when none is running.
#

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR/.."

# Ensure JAVA_HOME is configured
if [ -z "${JAVA_HOME:-}" ] || [ ! -d "${JAVA_HOME:-}" ]; then
    if [ -d "/Library/Java/JavaVirtualMachines/temurin-26.jdk/Contents/Home" ]; then
        export JAVA_HOME="/Library/Java/JavaVirtualMachines/temurin-26.jdk/Contents/Home"
    elif command -v /usr/libexec/java_home >/dev/null 2>&1; then
        export JAVA_HOME="$(/usr/libexec/java_home 2>/dev/null || true)"
    fi
fi
if [ -n "${JAVA_HOME:-}" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
export PATH="$ANDROID_SDK/platform-tools:$ANDROID_SDK/emulator:$PATH"
DEFAULT_AVD="Small_Phone"
PACKAGE="io.github.buliasz.liturgiahorarum"

BOLD="\033[1m"
GREEN="\033[0;32m"
BLUE="\033[0;34m"
RED="\033[0;31m"
NC="\033[0m"

log_info() { echo -e "${BLUE}${BOLD}==>${NC} ${BOLD}$1${NC}"; }
log_success() { echo -e "${GREEN}${BOLD}✔${NC} $1"; }
log_error() { echo -e "${RED}${BOLD}✖${NC} $1" >&2; }

show_help() {
    echo -e "${BOLD}Usage:${NC} ./scripts/run-android.sh [OPTIONS] [DEVICE_SERIAL]"
    echo ""
    echo "Builds, installs, and launches Liturgia Horarum on an Android emulator."
    echo "If no emulator is running, the AVD from --avd (default: $DEFAULT_AVD) is started in the background."
    echo ""
    echo -e "${BOLD}Build & Run Options:${NC}"
    echo "  --no-build            Skip the Gradle build and install the existing APK"
    echo "  --build-only          Build the APK without starting an emulator or launching"
    echo "  --release             Build/run the release variant instead of debug (needs the signing key, see README)"
    echo "  --fdroid              Build/run the fdroid flavor instead of play"
    echo "  --avd <NAME>          Run on this AVD, starting it when it is not running"
    echo "  --logs                Follow app logs (logcat) after launch"
    echo "  --list                List running devices and available AVDs, then exit"
    echo ""
    echo -e "${BOLD}Other Actions:${NC}"
    echo "  --adb <ARGS...>       Run an arbitrary adb command"
    echo "  -h, --help            Show this help message"
    echo ""
    echo -e "${BOLD}Examples:${NC}"
    echo "  ./scripts/run-android.sh                    # Build and launch on running (or newly started) emulator"
    echo "  ./scripts/run-android.sh emulator-5556      # Run on a specific emulator"
    echo "  ./scripts/run-android.sh --avd LH_Pixel_8   # Run on a specific AVD"
    echo "  ./scripts/run-android.sh --no-build --logs  # Reinstall last build, launch, follow logs"
}

BUILD_TYPE="debug"
FLAVOR="play"
SKIP_BUILD=false
SKIP_LAUNCH=false
FOLLOW_LOGS=false
TARGET_SERIAL=""
AVD_NAME=""

while [[ $# -gt 0 ]]; do
    case "$1" in
        --adb) shift; exec adb "$@" ;;
        --no-build) SKIP_BUILD=true; shift ;;
        --build-only) SKIP_LAUNCH=true; shift ;;
        --release) BUILD_TYPE="release"; shift ;;
        --fdroid) FLAVOR="fdroid"; shift ;;
        --logs) FOLLOW_LOGS=true; shift ;;
        --avd) AVD_NAME="${2:?--avd needs an AVD name}"; shift 2 ;;
        --list)
            echo -e "${BOLD}Running devices:${NC}"; adb devices
            echo -e "${BOLD}Available AVDs:${NC}"; emulator -list-avds
            exit 0
            ;;
        -h|--help) show_help; exit 0 ;;
        -*) log_error "Unknown option: $1"; show_help >&2; exit 2 ;;
        *) TARGET_SERIAL="$1"; shift ;;
    esac
done

case "$FLAVOR-$BUILD_TYPE" in
    play-debug) GRADLE_TASK=":app:assemblePlayDebug" ;;
    play-release) GRADLE_TASK=":app:assemblePlayRelease" ;;
    fdroid-debug) GRADLE_TASK=":app:assembleFdroidDebug" ;;
    fdroid-release) GRADLE_TASK=":app:assembleFdroidRelease" ;;
esac
APK_DIR="app/build/outputs/apk/$FLAVOR/$BUILD_TYPE"

# 1. Build
if [ "$SKIP_BUILD" = false ]; then
    log_info "Building $FLAVOR $BUILD_TYPE APK..."
    ./gradlew "$GRADLE_TASK"
    log_success "Build finished."
fi

if [ "$SKIP_LAUNCH" = true ]; then
    exit 0
fi

APK_PATH="$(ls -t "$APK_DIR"/*.apk 2>/dev/null | head -n 1 || true)"
if [ -z "$APK_PATH" ]; then
    log_error "No APK found in $APK_DIR. Run without --no-build first."
    exit 1
fi

# 2. Select the emulator, starting one if needed

# Serials of the online emulators; with an AVD name only the one running that AVD.
running_emulators() {
    local serial
    for serial in $(adb devices | awk 'NR > 1 && $1 ~ /^emulator-/ && $2 == "device" { print $1 }'); do
        if [ -z "${1:-}" ] || [ "$(adb -s "$serial" emu avd name 2>/dev/null </dev/null | head -n 1 | tr -d '\r')" = "$1" ]; then
            echo "$serial"
        fi
    done
}

if [ -z "$TARGET_SERIAL" ]; then
    TARGET_SERIAL="$(running_emulators "$AVD_NAME" | head -n 1)"
fi

if [ -z "$TARGET_SERIAL" ]; then
    AVD_NAME="${AVD_NAME:-$DEFAULT_AVD}"
    AVDS="$(emulator -list-avds)"
    if ! grep -qx "$AVD_NAME" <<<"$AVDS"; then
        log_error "AVD '$AVD_NAME' not found. Available: $(tr '\n' ' ' <<<"$AVDS")"
        exit 1
    fi
    log_info "Starting AVD $AVD_NAME..."
    nohup emulator -avd "$AVD_NAME" >/dev/null 2>&1 &

    log_info "Waiting for the emulator to come online..."
    for _ in $(seq 1 120); do
        TARGET_SERIAL="$(running_emulators "$AVD_NAME" | head -n 1)"
        [ -n "$TARGET_SERIAL" ] && break
        sleep 2
    done
    if [ -z "$TARGET_SERIAL" ]; then
        log_error "Emulator did not come online within 4 minutes."
        exit 1
    fi
fi

if [ "$(adb -s "$TARGET_SERIAL" get-state 2>/dev/null || true)" != "device" ]; then
    log_error "Device '$TARGET_SERIAL' is not online. Run './scripts/run-android.sh --list' to check."
    exit 1
fi

log_info "Waiting for $TARGET_SERIAL to finish booting..."
BOOTED=false
for _ in $(seq 1 120); do
    if [ "$(adb -s "$TARGET_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
        BOOTED=true
        break
    fi
    sleep 2
done
if [ "$BOOTED" = false ]; then
    log_error "$TARGET_SERIAL did not finish booting within 4 minutes."
    exit 1
fi
log_success "Device ready: $TARGET_SERIAL"

# 3. Install and launch
log_info "Installing $(basename "$APK_PATH")..."
if ! adb -s "$TARGET_SERIAL" install -r "$APK_PATH"; then
    log_error "Installation failed. If the installed app has another signature (debug or release), uninstall it first; this deletes its settings:"
    echo "  ./scripts/run-android.sh --adb -s $TARGET_SERIAL uninstall $PACKAGE" >&2
    exit 1
fi

log_info "Launching $PACKAGE..."
adb -s "$TARGET_SERIAL" shell am force-stop "$PACKAGE"
adb -s "$TARGET_SERIAL" shell am start -n "$PACKAGE/.MainActivity" >/dev/null

if [ "$FOLLOW_LOGS" = true ]; then
    PID=""
    for _ in $(seq 1 10); do
        PID="$(adb -s "$TARGET_SERIAL" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
        [ -n "$PID" ] && break
        sleep 1
    done
    log_success "App launched! Streaming logs (Ctrl+C to stop)..."
    if [ -n "$PID" ]; then
        adb -s "$TARGET_SERIAL" logcat --pid="$PID"
    else
        adb -s "$TARGET_SERIAL" logcat
    fi
else
    log_success "App launched on $TARGET_SERIAL."
    echo -e "\n${BOLD}Tip:${NC} Run ${GREEN}./scripts/run-android.sh --logs${NC} to view live logs, or ${GREEN}./scripts/run-android.sh --no-build${NC} for faster relaunches."
fi
