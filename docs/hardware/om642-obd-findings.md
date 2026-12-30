# OM642 Sprinter OBD-II findings

Results from a 2018 Mercedes Sprinter NCV3 with the OM642 V6 diesel, read through a Veepeak OBDCheck BLE+ (ELM327 v2.2) in August 2026. Everything here comes from one vehicle. Other model years and calibrations may differ.

## Controllers that respond

| Response header | Request address | Controller |
|---|---|---|
| 7E8 | 7E0 | Engine |
| 7E9 | 7E1 | Transmission |
| 7EC | 7E4 | A third powertrain controller, not identified |

A functional request to 7DF gets three response lines, so a parser has to handle several controllers answering at once.

## Standard PIDs

| PID | Channel | Result |
|---|---|---|
| 0104 | Engine load | Works |
| 0105 | Coolant temperature | Works |
| 010B | Manifold pressure | `NO DATA` |
| 010C | RPM | Works |
| 010D | Vehicle speed | Works |
| 010F | Intake air temperature | `NO DATA`; use 0168 |
| 0111 | Throttle | Works, but reads the diesel intake flap |
| 012F | Fuel level | Works |
| 0133 | Barometric pressure | Works |
| 0142 | Module voltage | Works |
| 0146 | Ambient temperature | Works |
| 015C | Engine oil temperature | Works |
| 015E | Fuel rate | Works; `(256A + B) / 20` L/h |
| 0166 | Mass airflow | Works; sensor A is `(256B + C) / 32` g/s |
| 0168 | Intake air temperature | Works; sensor 1 is `B - 40` °C |

## Transmission temperature

Send service 21, record 30, to the transmission controller:

```
ATSH7E1
2130
```

The positive response is `61 30` followed by 24 data bytes. Counting from zero after `61 30`:

**Transmission fluid temperature in °C = data byte 11 − 50**

### Evidence

Two drives logged the full record on every polling cycle, alongside coolant, oil temperature and RPM.

| | Warm restart | Cold start |
|---|---|---|
| Samples | 2,495 | 5,749 |
| Duration | 29 min | 71 min |
| Range of byte 11 | 66 to 99 °C | 33 to 103 °C |
| Largest gap below coolant | 25 °C | 49 °C |
| Correlation with coolant | 0.83 | 0.78 |

- **Stability:** byte 11 changes by about 0.1 counts between readings, as a fluid temperature should. It was the only byte of the 24 that behaved like a warming fluid.
- **Independence from coolant:** at idle the byte follows coolant closely, which makes it look like a copy of the coolant reading. Under load it separates. On the cold start it read 46 °C while coolant read 95 °C, then converged as the fluid warmed.
- **Offset:** during a warm-up at idle, where the fluid and coolant heat together, `byte 11 - 50` matched the coolant PID within 1 °C at 30, 50, 65 and 90 °C. A wrong offset would show the same gap at every point.

A Bluetooth capture of the Car Scanner app showed its transmission temperature gauge reading the same byte.

Downsampled data from both drives is in [evidence/](evidence/).

### Rejected candidates

| Candidate | Why it was rejected |
|---|---|
| Record 21 30, byte 1, as `63 - raw` | Fit six parked readings, then jumped between 6 and 59 °C within seconds at operating RPM |
| Record 21 30, byte 18 | A status field; bit 7 is set when the engine is running |
| `22 05 43` at 7E1 | `7F 22 11`, service not supported |
| `21 90` at 7E1 | `7F 21 12`, record does not exist |

Byte 1 failed because every early sample came from a parked van. Identifying a temperature byte takes a continuous log that includes time under load.

## Boost pressure

No request tried on this van returns boost or manifold pressure:

| Request | Result |
|---|---|
| `010B` | `NO DATA` |
| `22 20 C4` at 7E0 | `7F 22 31` in both the default and extended sessions |
| `22 80 32` and `22 80 10` at 7E0 | `7F 22 31` |
| Service 21 at 7E0 | `7F 21 11`, service not supported |

The app estimates it from airflow instead:

```
MAP (kPa) = MAF (g/s) × IAT (K) × 34.44 / (VE × 2.987 × RPM)
boost     = MAP − barometric pressure
```

VE is volumetric efficiency, taken from a curve by RPM. The curve is a typical shape for a boosted diesel and has not been calibrated on this engine. The airflow input reached 152 g/s in full-throttle pulls at 3,400 to 3,600 RPM. With no independent pressure reading on this van, the estimate remains unverified.
