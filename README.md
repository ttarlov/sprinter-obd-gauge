# Sprinter OBD Gauge

An Android gauge app for the Mercedes Sprinter NCV3 with the OM642 V6 diesel. It reads the engine and transmission controllers through a Bluetooth LE OBD-II dongle and shows live coolant, transmission and oil temperature, plus estimated boost.

Transmission temperature on this van has no standard OBD-II PID. The app decodes it from a Mercedes-specific record. [How that byte was identified](docs/hardware/om642-obd-findings.md) is written up with the drive data behind it.

![Dashboard with coolant, transmission, oil and boost tiles](app/src/testDemo/screenshots/dashboard_landscape.png)

## Features

- **Gauges:** coolant, transmission and oil temperature, estimated boost, RPM, engine load, fuel level, fuel rate, instant and day-average MPG, GPS-corrected speed, elevation, and pace (minutes per 10 miles).
- **Layout:** a grid you rearrange by long-pressing, with four tile sizes and separate portrait and landscape layouts.
- **Gauge styles:** digital, analog needle, LED bar arc, and a cartoon face that sweats as the temperature climbs.
- **Thresholds:** caution and danger levels are editable per gauge.
- **Recording:** logs channels to CSV on the device, with sharing from the app.
- **Maintenance tracker:** service items and intervals, seeded for this van and fully editable.
- **Connection handling:** a foreground service reconnects after key-off and shuts itself down when the engine is off and nobody is watching.

| Needle | Bar arc | Face |
|---|---|---|
| ![Needle gauge](app/src/testDemo/screenshots/gauge_needle_green_landscape.png) | ![Bar arc gauge](app/src/testDemo/screenshots/gauge_bar_arc_amber_landscape.png) | ![Face gauge](app/src/testDemo/screenshots/gauge_face_hot_landscape.png) |

## Hardware

Tested on one vehicle: a 2018 Sprinter NCV3 with the OM642, using a Veepeak OBDCheck BLE+ dongle. The Bluetooth layer also probes for the service IDs used by other ELM327-style BLE dongles, but those are untested.

The app only reads. It sends no security-access requests, writes no coding, and clears no fault codes.

Boost is an estimate, and the app labels it that way. This engine controller does not answer the standard manifold-pressure PID, so boost is computed from airflow, intake temperature, RPM and barometric pressure. It has not been checked against a mechanical gauge.

## Build

You need JDK 17 and the Android SDK (compile SDK 36). The app runs on Android 8.0 (API 26) and later.

```
./gradlew :app:assembleDemoDebug   # simulated data, no dongle needed
./gradlew :app:assembleProdDebug   # real Bluetooth connection
./gradlew test ktlintCheck detekt  # unit tests and lint
```

The demo and prod builds share an application ID, so installing one replaces the other.

### Optional settings

The Van screen and home-screen widget show data from a private tracker server. They stay empty unless you supply your own endpoint in `local.properties`:

```
VAN_STATUS_URL=https://example.com/api/vanstatus
MAPS_API_KEY=your-google-maps-key
```

The app sends `GET <VAN_STATUS_URL>?hours=N` with an `x-widget-token` header. You enter the token in the app's settings. `VanStatusParserTest` has a complete sample of the expected JSON.

## Code layout

| Module | Contents |
|---|---|
| `:app` | Compose UI, foreground service, settings, recording, maintenance, van screen |
| `:core:model` | Shared interfaces and types, no Android dependencies |
| `:core:protocol` | ELM327 setup, response parsing, PID decoding, polling, computed channels |
| `:core:ble` | Bluetooth scanning, connection and reconnection |
| `:core:testing` | Simulated dongle and vehicle data for tests and the demo build |

The main technical choices are in [docs/decisions.md](docs/decisions.md). Tags such as `OBD-60` in code comments are work-item IDs from a private tracker.

## How it was built

Claude agents wrote the code, working from written specs under human direction, with separate agents reviewing each change. [docs/agent-workflow.md](docs/agent-workflow.md) describes the process.

## License

MIT. See [LICENSE](LICENSE), and [NOTICE](NOTICE) for third-party attribution.
