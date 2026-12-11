# ORBITA

**A synthwave home screen for Android TV / Google TV**, drawn entirely on a `Canvas`: neon lights, a retro sun, and a sky that changes colour with the time of day. On top of that, live widgets: weather, news, live satellite images of the Earth, and football scores.

Built for and tested on a **Chromecast with Google TV (HD)**, which has a 32-bit CPU, 1.4 GB of RAM and a 720p display. The app is deliberately lightweight: no AndroidX, no third-party libraries, ~2,700 lines of Kotlin, and a ~200 KB release APK.

![ORBITA home](docs/home.png)

## Features

| | |
|---|---|
| **Synthwave UI** | Striped retro sun, wireframe mountains, perspective grid, stars, particles, neon glow and an animated focus frame. ~30 fps on a low-end TV stick. |
| **Time-of-day sky** | Seven phases (night, dawn, morning, day, sunset, evening, night). Colours blend smoothly over the hour before each change. The screen also dims at night and pixel-shifts against burn-in. |
| **Apps row** | All Leanback apps with their banners. The tint of the scene follows the selected app's dominant colour. |
| **Weather** | Current conditions plus a 3-day forecast with animated icons ([Open-Meteo](https://open-meteo.com/)). |
| **News** | Top headlines rotating every 9 s; OK opens the article (ANSA RSS). |
| **Earth live** | The latest full-disk images from geostationary weather satellites (Meteosat, GOES-19, Himawari-9), rotating with a crossfade ([CIRA/RAMMB SLIDER](https://slider.cira.colostate.edu/)). |
| **Live football** | Serie A and Champions League matches: live minute, a gold flash plus a banner when someone scores, and auto-paging. |
| **Live standings** | The Serie A table, updated with in-progress results, with ▲▼ arrows and colour-coded zones. |
| **Fantasy football page** | Your squad with probable line-ups and live bonus/malus. Optional; configured over adb. |
| **Screensaver** | A `DreamService` with a floating clock, weather, headlines and live matches. |
| **Real home screen** | An optional accessibility service that replaces the stock Google TV home whenever it appears, without modifying the system. |

## Screenshots

| Sunset | Night |
|---|---|
| ![Sunset](docs/sunset.png) | ![Night](docs/night.png) |
| **Live standings** | **Screensaver** |
| ![Standings](docs/standings.png) | ![Screensaver](docs/screensaver.png) |

## How it works

- **Rendering:** a single custom `View` (`NeonView` → `LauncherView` / `AmbientView`) draws everything in fixed 1280×720 design coordinates, scaled to the screen. The neon glow uses multi-pass strokes instead of blur, which is much cheaper on weak GPUs.
- **Data:** each widget has a small client in `Data.kt`, `Fanta.kt` or `Portafoglio.kt`. Each client runs on a single background thread with `HttpURLConnection` and pushes results to the UI thread. Polling adapts to the situation: every 30 s while a match is live, every 10 min otherwise. All network traffic is HTTPS, and cleartext is disabled.
- **Home override:** Google TV doesn't let third-party launchers replace its home. `HomeService` is an accessibility service that only receives `TYPE_WINDOW_STATE_CHANGED` events from the Google TV launcher package. It cannot read keys or window content. When that launcher comes to the front, the service brings ORBITA forward instead.

## Build & install

Requirements: JDK 17, the Android SDK, and a device with adb enabled (on Google TV: *Settings → System → Developer options → Wireless debugging*).

```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Then pick one:
- **Use it as an app:** it appears among your apps as ORBITA.
- **Use it as the home screen:** go to *Settings → System → Accessibility → "ORBITA come home"* and turn it on. Turn it off to get the stock home back.
- **Screensaver:**
  ```bash
  adb shell settings put secure screensaver_components dev.orbita.tv/.OrbitaDream
  ```

### Optional settings (over adb)

```bash
# Preview a time of day (decimal hours, -1 = real time)
adb shell am start -n dev.orbita.tv/.LauncherActivity --ef ora 18.5

# Fantasy football squad: comma-separated surnames, optionally "Name/Team"
adb shell am start -n dev.orbita.tv/.LauncherActivity --es rosa "'Name1,Name2/Team'"
```

The weather location is set in `MeteoClient` (`Data.kt`).

## Notes

- The football scores and standings use ESPN's public but **unofficial** endpoints. The probable line-ups are parsed from a public newspaper page. Both can change or break without notice. This is a personal, non-commercial project, and nothing here is affiliated with the data providers.
- The UI text is in Italian.

## License

MIT
