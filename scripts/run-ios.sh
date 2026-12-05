#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Liturgia Horarum iOS Runner Script
# Builds the iOS host app and launches it in Device Hub / iOS Simulator.
#

set -euo pipefail

# Unset conflicting Android preference environment variables
unset ANDROID_PREFS_ROOT

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -d "$SCRIPT_DIR/iosApp" ]; then
    cd "$SCRIPT_DIR"
elif [ -d "$SCRIPT_DIR/../iosApp" ]; then
    cd "$SCRIPT_DIR/.."
fi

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

# Colors for terminal output
BOLD="\033[1m"
GREEN="\033[0;32m"
BLUE="\033[0;34m"
YELLOW="\033[0;33m"
RED="\033[0;31m"
NC="\033[0m"

log_info() {
    echo -e "${BLUE}${BOLD}==>${NC} ${BOLD}$1${NC}"
}

log_success() {
    echo -e "${GREEN}${BOLD}✔${NC} $1"
}

log_warn() {
    echo -e "${YELLOW}${BOLD}⚠${NC} $1"
}

log_error() {
    echo -e "${RED}${BOLD}✖${NC} $1"
}

show_help() {
    echo -e "${BOLD}Usage:${NC} ./scripts/run-ios.sh [OPTIONS] [DEVICE_NAME_OR_UDID]"
    echo "       or: ./scripts/run-ios.sh [OPTIONS] [DEVICE_NAME_OR_UDID]"
    echo ""
    echo "Builds, launches, and manages Liturgia Horarum in Device Hub / iOS Simulator."
    echo ""
    echo -e "${BOLD}Build & Run Options:${NC}"
    echo "  --no-build            Skip build and use existing build artifact"
    echo "  --build-only          Build iOS app without booting simulator or launching"
    echo "  --release             Build/run in Release configuration instead of Debug"
    echo "  --logs                Follow app logs in terminal after launch"
    echo "  --list                List available iOS simulators and exit"
    echo ""
    echo -e "${BOLD}App Store / TestFlight Actions:${NC}"
    echo "  --testflight          Archive and upload to App Store Connect / TestFlight"
    echo ""
    echo -e "${BOLD}Simulator Actions:${NC}"
    echo "  --screenshot [PATH]   Capture simulator screenshot to file and exit"
    echo "  --home                Switch to simulator home screen"
    echo "  --appearance [MODE]   Set simulator appearance: 'light' or 'dark'"
    echo "  --simctl <ARGS...>    Run an arbitrary 'xcrun simctl' command"
    echo "  --git <ARGS...>       Run a git command cleanly"
    echo "  --exec <CMD...>       Run any command under the runner environment"
    echo "  -h, --help            Show this help message"
    echo ""
    echo -e "${BOLD}Examples:${NC}"
    echo "  ./scripts/run-ios.sh                        # Build and launch in Device Hub / iOS Simulator"
    echo "  ./scripts/run-ios.sh \"iPhone 17\"            # Run on iPhone 17"
    echo "  ./scripts/run-ios.sh --no-build             # Quick launch without rebuilding"
    echo "  ./scripts/run-ios.sh --screenshot out.png   # Capture screenshot of booted simulator"
    echo "  ./scripts/run-ios.sh --home                 # Go to home screen"
    echo "  ./scripts/run-ios.sh --appearance dark      # Switch simulator to dark mode"
    echo "  ./scripts/run-ios.sh --simctl list devices  # List simulator devices via simctl"
    echo "  ./scripts/run-ios.sh --testflight           # Push to TestFlight via upload_to_app_store.sh"
}

BUNDLE_ID="io.github.buliasz.liturgiahorarum"
SKIP_BUILD=false
SKIP_LAUNCH=false
CONFIGURATION="Debug"
FOLLOW_LOGS=false
TARGET_DEVICE=""

# Parse flags and arguments
while [[ $# -gt 0 ]]; do
    case "$1" in
        --testflight|--appstore)
            shift
            exec "$SCRIPT_DIR/scripts/upload_to_app_store.sh" "$@"
            ;;
        --home)
            xcrun simctl terminate booted "$BUNDLE_ID" 2>/dev/null || true
            exit 0
            ;;
        --screenshot)
            SCREENSHOT_PATH="${2:-ios_screenshot.png}"
            xcrun simctl io booted screenshot "$SCREENSHOT_PATH"
            echo "Screenshot captured: $SCREENSHOT_PATH"
            exit 0
            ;;
        --appearance)
            APPEARANCE_MODE="${2:-light}"
            xcrun simctl ui booted appearance "$APPEARANCE_MODE"
            log_success "Simulator appearance set to: $APPEARANCE_MODE"
            exit 0
            ;;
        --simctl)
            shift
            xcrun simctl "$@"
            exit $?
            ;;
        --git)
            shift
            git "$@"
            exit $?
            ;;
        --exec)
            shift
            "$@"
            exit $?
            ;;
        --build-only)
            SKIP_LAUNCH=true
            shift
            ;;
        --no-build)
            SKIP_BUILD=true
            shift
            ;;
        --release)
            CONFIGURATION="Release"
            shift
            ;;
        --logs)
            FOLLOW_LOGS=true
            shift
            ;;
        --list)
            xcrun simctl list devices available
            exit 0
            ;;
        -h|--help)
            show_help
            exit 0
            ;;
        *)
            TARGET_DEVICE="$1"
            shift
            ;;
    esac
done

if [ -n "${JAVA_HOME:-}" ]; then
    log_info "Using JAVA_HOME: $JAVA_HOME"
fi

APP_PATH="iosApp/build/${CONFIGURATION}-iphonesimulator/iosApp.app"

# 1. Build
if [ "$SKIP_BUILD" = false ]; then
    log_info "Building iOS app (${CONFIGURATION})..."
    xcodebuild \
        -project iosApp/iosApp.xcodeproj \
        -scheme iosApp \
        -sdk iphonesimulator \
        -configuration "$CONFIGURATION" \
        -destination "generic/platform=iOS Simulator" \
        CODE_SIGNING_ALLOWED=NO \
        CODE_SIGN_IDENTITY="" \
        CODE_SIGNING_REQUIRED=NO \
        SYMROOT=build \
        build
    log_success "Build completed successfully."
else
    if [ ! -d "$APP_PATH" ]; then
        log_error "App bundle not found at $APP_PATH. Please run without --no-build first."
        exit 1
    fi
    log_info "Skipping build as requested."
fi

if [ "$SKIP_LAUNCH" = true ]; then
    log_success "Build completed. Skipping simulator launch as requested (--build-only)."
    exit 0
fi

# 2. Select Simulator Device
BOOTED_DEVICE_UDID="$(xcrun simctl list devices booted | grep -E "iPhone|iPad|SE" | grep "(Booted)" | head -n 1 | grep -o -E '[0-9A-F]{8}-([0-9A-F]{4}-){3}[0-9A-F]{12}' || true)"
if [ -z "$BOOTED_DEVICE_UDID" ]; then
    BOOTED_DEVICE_UDID="$(xcrun simctl list devices booted | grep "(Booted)" | head -n 1 | grep -o -E '[0-9A-F]{8}-([0-9A-F]{4}-){3}[0-9A-F]{12}' || true)"
fi

if [ -n "$TARGET_DEVICE" ]; then
    DEVICE_TO_BOOT="$TARGET_DEVICE"
elif [ -n "$BOOTED_DEVICE_UDID" ]; then
    DEVICE_TO_BOOT="$BOOTED_DEVICE_UDID"
    BOOTED_DEVICE_NAME="$(xcrun simctl list devices booted | grep "$BOOTED_DEVICE_UDID" | head -n 1 | sed -E 's/^[[:space:]]+//; s/[[:space:]]*\([0-9A-F-]+\).*//' || true)"
    if [ -n "$BOOTED_DEVICE_NAME" ]; then
        log_info "Using currently booted simulator: $BOOTED_DEVICE_NAME (UDID: $BOOTED_DEVICE_UDID)."
    else
        log_info "Using currently booted simulator (UDID: $BOOTED_DEVICE_UDID)."
    fi
else
    # Find preferred or first available iPhone simulator
    if xcrun simctl list devices available | grep -q "SE 18.6"; then
        DEVICE_TO_BOOT="SE 18.6"
    elif xcrun simctl list devices available | grep -q "iPhone 18 Pro"; then
        DEVICE_TO_BOOT="iPhone 18 Pro"
    elif xcrun simctl list devices available | grep -q "iPhone 17"; then
        DEVICE_TO_BOOT="iPhone 17"
    elif xcrun simctl list devices available | grep -q "iPhone 16"; then
        DEVICE_TO_BOOT="iPhone 16"
    else
        DEVICE_TO_BOOT="$(xcrun simctl list devices available | grep -E "iPhone" | head -n 1 | sed -E 's/^[[:space:]]+//; s/[[:space:]]*\([0-9A-F-]+\).*//' || true)"
    fi
    if [ -z "$DEVICE_TO_BOOT" ]; then
        log_error "No available iPhone simulator found. Run './scripts/run-ios.sh --list' to check installed devices."
        exit 1
    fi
fi

# 3. Boot simulator if needed
log_info "Booting simulator: $DEVICE_TO_BOOT..."
xcrun simctl boot "$DEVICE_TO_BOOT" 2>/dev/null || true

# 4. Open Device Hub / Simulator app
log_info "Opening Device Hub / Simulator..."
if [ -d "/Applications/Xcode.app/Contents/Applications/DeviceHub.app" ]; then
    open -a "/Applications/Xcode.app/Contents/Applications/DeviceHub.app" 2>/dev/null || open -a Simulator 2>/dev/null || true
else
    open -a Simulator 2>/dev/null || true
fi

# 5. Install app
log_info "Installing $APP_PATH onto booted simulator..."
xcrun simctl install booted "$APP_PATH"
log_success "App installed."

# 6. Launch app
log_info "Launching Liturgia Horarum ($BUNDLE_ID)..."
xcrun simctl terminate booted "$BUNDLE_ID" 2>/dev/null || true

if [ "$FOLLOW_LOGS" = true ]; then
    log_success "App launched! Streaming logs (Ctrl+C to stop)..."
    xcrun simctl launch --console-pty booted "$BUNDLE_ID"
else
    PID="$(xcrun simctl launch booted "$BUNDLE_ID" | tr -d '\r\n')"
    log_success "App launched successfully ($PID)!"
    echo -e "\n${BOLD}Tip:${NC} Run ${GREEN}./scripts/run-ios.sh --logs${NC} to view live logs, or ${GREEN}./scripts/run-ios.sh --no-build${NC} for faster relaunches."
fi
