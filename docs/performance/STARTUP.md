# Cold start: how it is measured and what makes it faster

## Measuring it

Always on the emulator (`emulator-5554`), never on a phone that holds real data, and always with the `perf` build: it is
non-debuggable and shrunk like release, while a debuggable build runs Compose several times slower and says nothing about real
startup.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
export ANDROID_SERIAL=emulator-5554
./gradlew :app:assemblePerf
adb -s emulator-5554 install -r app/build/outputs/apk/perf/app-perf.apk
scripts/startup.sh 8 none      # just installed, nothing compiled ahead of time
scripts/startup.sh 8 profile   # baseline profile installed and compiled, as after an install from Play
```

`scripts/startup.sh` refuses to run unless the serial is an emulator. It force-stops the app and runs `am start -W` the given
number of times, printing each `TotalTime`, the median and range, and the host's load average before and after. The emulator
shares the Mac's CPUs: a run taken while another build is going (load above about 4) is noise, so record the load with every
number and compare only runs taken at similar load. A first-run user sees the welcome page; for the returning-user path (Home with
a ledger) tap "Look around with sample data" once after installing, then measure. `adb shell pm clear app.passbook` returns to the
welcome page.

For a breakdown, record a Perfetto trace (`am`, `view`, `gfx`, `dalvik` categories, `atrace_apps: app.passbook`) around one
`am start -W` and open it in ui.perfetto.dev.

## Macrobenchmark and the baseline profile

The `:baselineprofile` module drives the app from outside:

- `BaselineProfileGenerator` records the profile: cold start to Home (entering sample data through the welcome page, since the
  non-debuggable builds ignore the demo launch flag), scrolling Home, opening Transactions and scrolling it, opening one transaction.
- `StartupBenchmark` times cold start to Home on the sample ledger with nothing compiled and with the profile, 10 runs each.

Both need Android 13+ or a rooted device; the API 36 emulator image is fine. To keep the phone out of it, build the APKs with
Gradle and run them with adb against the emulator, rather than with Gradle's `connected...` tasks (which use every attached device
unless `ANDROID_SERIAL` is set):

```sh
./gradlew :app:assembleNonMinifiedPerf :baselineprofile:assembleNonMinifiedPerf
adb -s emulator-5554 install -r app/build/outputs/apk/nonMinifiedPerf/app-nonMinifiedPerf.apk
adb -s emulator-5554 install -r baselineprofile/build/outputs/apk/nonMinifiedPerf/baselineprofile-nonMinifiedPerf.apk
adb -s emulator-5554 shell am instrument -w \
  -e class app.passbook.baselineprofile.BaselineProfileGenerator \
  -e androidx.benchmark.suppressErrors EMULATOR \
  app.passbook.baselineprofile/androidx.test.runner.AndroidJUnitRunner
# Start from the welcome page (`adb -s emulator-5554 shell pm clear app.passbook`) so it is in the profile too.
# About 10 minutes. The run prints where it wrote the profile; pull it over both committed files:
adb -s emulator-5554 pull /sdcard/Android/media/app.passbook.baselineprofile/BaselineProfileGenerator_generate-startup-prof.txt \
  app/src/main/generated/baselineProfiles/baseline-prof.txt
cp app/src/main/generated/baselineProfiles/baseline-prof.txt app/src/main/generated/baselineProfiles/startup-prof.txt
```

`baseline-prof.txt` is what ART compiles ahead of time; `startup-prof.txt` tells R8 which classes to put first in the DEX
file in the shrunk builds. The generator writes one file because it is run with `includeInStartupProfile = true`.

The startup benchmark runs the same way with the `benchmarkPerf` APKs and `-e class app.passbook.baselineprofile.StartupBenchmark`.
Its results are printed by `am instrument` and written as JSON in the same directory on the device.

The profile is committed at `app/src/main/generated/baselineProfiles/baseline-prof.txt`, so every build type that is not
debuggable (`perf`, `release`) compiles it into `assets/dexopt/baseline.prof`. `androidx.profileinstaller` copies it into place on
first launch for installs that do not come from Play, so a sideloaded APK uses it too. Check that it is packaged with
`unzip -l app/build/outputs/apk/perf/app-perf.apk | grep dexopt`. Regenerate it after large UI changes.
