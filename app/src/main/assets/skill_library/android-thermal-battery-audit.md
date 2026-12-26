---
name: android-thermal-battery-audit
description: Diagnose Android overheating, idle heat, throttling, and battery drain read-only via ADB thermal, battery, and wakelock signals.
---
# Android Thermal and Battery Audit

Use this playbook to diagnose overheating, charging heat, idle battery drain, or thermal throttling on an Android device using read-only ADB checks.

## Safety Stops First
- Work read-only first: do not kill system services, wipe battery stats, disable thermal daemons, or change governor settings.
- Ask for explicit approval before changing any device setting or force-stopping user apps.
- If battery temperature is critically high (above 45C idle or swelling suspected), stop active tests and advise unplugging and cooling immediately.

## Read-Only Signal Collection
1. **Thermal status & zones:** `adb shell dumpsys thermalservice` (throttling status, skin/CPU/battery temperatures).
2. **Battery state:** `adb shell dumpsys battery` (temperature in tenths of C, level, charging source, voltage, health).
3. **Top CPU consumers:** `adb shell top -b -n 1 -m 15` to spot runaway loops, indexing, or rendering spins.
4. **Wakelocks & alarms:** `adb shell dumpsys power` and `adb shell dumpsys alarm` for stuck partial wakelocks preventing deep sleep.
5. **JobScheduler / WorkManager:** `adb shell dumpsys jobscheduler` for constantly retrying background jobs.
6. **BatteryStats summary:** `adb shell dumpsys batterystats --charged` focusing on screen-on vs screen-off drain, cellular/Wi-Fi radio active time, and top UIDs.

## Triage Matrix
- **Hot while screen off & idle:** suspect partial wakelock, stuck retry job, foreground service loop, or weak cellular signal scanning.
- **Hot only while charging:** inspect charge wattage/adapter heat, concurrent gaming/camera load, or poor thermal dissipation in case.
- **Hot with UI stutter:** inspect GPU/Compose recomposition, unbounded bitmap decoding, or thermal throttling capping big CPU cores.

## Reporting Format
Summarize observed temps, top 3 offending packages/processes, whether charging/radio/CPU dominates, and the safest reversible next step.
