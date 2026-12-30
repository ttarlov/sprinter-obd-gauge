# Technical decisions

Code comments refer to these entries by number. Gaps in the numbering are decisions about the private development process.

## Contract freeze in :core:model

`ObdLink`, `VehicleDataSource`, `PidDefinition`, `ObdRequest`, `Reading`, `LinkState`, `LinkError`, `MeasurementUnit` and `PollPriority` are frozen. The other modules are built and tested against them independently, so a change needs a recorded decision first.

- `ObdRequest` is a sealed interface with a standard-PID form and a mode-22 form. The second carries the header and receive filter that Mercedes requests need.
- `PidDefinition.verified` is false for any decode not yet confirmed on the vehicle, and the UI shows a badge for it.

## D1: Custom ELM327 layer with vendored scaling tables

The protocol layer is custom. The two open-source libraries considered, obd-java-api and kotlin-obd-api, do not support setting CAN headers and receive filters (`ATSH`, `ATCRA`) or mode-22 requests, and this app needs both.

The scaling formulas for six standard PIDs were transcribed from kotlin-obd-api under Apache 2.0 and checked against the public SAE J1979 definitions. See [NOTICE](../NOTICE).

## D2: Hilt for dependency injection

Hilt checks the dependency graph at compile time, so a wiring mistake fails the build. Koin resolves its graph at runtime, where the same mistake would only show up on a device. `:core:model`, `:core:protocol` and `:core:testing` stay plain Kotlin with no injection annotations.

## D9: Three added measurement units

`GRAMS_PER_SECOND`, `LITERS_PER_HOUR` and `VOLTS` were added to `MeasurementUnit` after the freeze, for airflow, fuel rate and module voltage. No existing member changed.

## D10: kotlinx-serialization for the van status payload

This is the app's only JSON parsing of network data. `org.json` is a stub on the Android unit-test classpath, so using it would have made the parser harder to test. HTTP uses `HttpURLConnection`, with no client library.

## D11: Glance and WorkManager for the home-screen widget

Glance renders the widget from cached data. WorkManager refreshes the cache every 15 minutes, which is the shortest periodic interval Android allows. The widget never touches the OBD connection service.

## D12: Google Maps on the van screen

The map loads only when an API key is set and Google Play Services is available. Otherwise a placeholder is drawn. The key comes from `local.properties` and defaults to empty.

## D13: Static map image for the widget

The widget shows a cached Maps Static API image. A new image is requested only when the van is more than 30 m from where the cached one was taken, so a parked van makes no requests. The image is excluded from device backups because it shows the van's location.
