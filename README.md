# OpenCode Mobile

An Android Material 3 client for [OpenCode](https://opencode.ai/) running inside Debian under Termux + proot-distro.

## Features in the initial build

- Material 3 Compose interface with Home, Chat, Files and Models tabs.
- Termux bootstrap: Russian Termux main mirror, proot-distro, Debian, Node.js and `@opencode/cli`.
- Starts OpenCode Server on the local loopback interface.
- Creates sessions, sends prompts and waits for agent completion.
- Displays assistant text and tool call input/output from session messages.
- Browses Debian files, reads text files and saves them through Android's document picker.
- Connects common provider API keys and writes custom OpenAI-compatible provider definitions.
- Changes the session model using `provider/model` syntax.

## Requirements

- Android 8.0+ (arm64 device recommended; Termux handles the device architecture).
- Termux installed from F-Droid or the official Termux GitHub releases.
- Open Termux once, then allow external applications to run commands. The app uses Termux's `RUN_COMMAND` service; it does not root the phone.
- Enough free storage for Debian and Node packages.

## Setup

1. Install and launch Termux.
2. In Termux, enable external command execution (Termux settings / `~/.termux/termux.properties`, `allow-external-apps=true`) and grant the RUN_COMMAND permission to OpenCode Mobile when prompted.
3. Open OpenCode Mobile → Home → Install environment.
4. The bootstrap switches the Termux main repository to the official-listed Russian `mirror.surf` mirror, installs `proot-distro` and Node.js, installs Debian, then installs `@opencode/cli` inside Debian.
5. Start OpenCode Server from Home. Add a provider key and select a model in Models.

Install log: `~/.opencodemobile/install.log` in Termux. Server log: `~/opencode-server.log` inside Debian.

## Build

GitHub Actions builds a debug APK on pushes, pull requests and manual workflow dispatch. The APK is uploaded as the `opencode-mobile-debug` workflow artifact for 14 days. The workflow does not create GitHub Releases.

## Notes

- This project talks to the local OpenCode HTTP API; it does not embed or emulate the terminal TUI.
- Termux is a separate app and must be installed by the user. Android does not allow this app to silently install Termux or its bootstrap root filesystem.
- Provider credentials are stored by OpenCode in its Debian configuration. Custom provider API keys are written to `~/.config/opencode/opencode.json`.
- The first version is an early scaffold. OAuth/device-code provider login, live event streaming, rich permission prompts and binary file previews are not implemented yet.
