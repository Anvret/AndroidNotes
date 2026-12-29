---
name: device
description: Builds, installs and runs AndroidNotes on the Lenovo tablet and reads its filtered logs. Use whenever a change must be tried on the real device (ink latency, a crash, a screen), instead of writing adb or logcat commands by hand.
---

# device

All device work goes through `bash scripts/device.sh`, which keeps the output short.

| Need | Command |
| --- | --- |
| Is the tablet connected? | `bash scripts/device.sh check` |
| Try the current code | `bash scripts/device.sh run` (build, install, launch, warnings and errors) |
| Install only | `bash scripts/device.sh install` |
| Logs after the user tried something | `bash scripts/device.sh log` |
| The app crashed | `bash scripts/device.sh crash` |
| Wireless debugging | `bash scripts/device.sh connect <ip:port>` (the user reads it in Developer options) |

Rules:
- Never run raw `adb logcat` or read full Gradle output: they cost thousands of tokens.
- Ink latency and stylus feel are judged by the user, on the tablet. After `run`, tell the user what
  to try (in French) and wait for their feedback; then read `log` if something went wrong.
- No device: tell the user to plug the tablet in with USB debugging on, or give the wireless
  debugging address. Do not retry in a loop.
