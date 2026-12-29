# Speech latency benchmark

Measures the time from pressing Speak to the first sound in the Qt client with an ElevenLabs voice, on simulated networks and with texts of about 30, 120, 500 and 1,000 characters. The device voice and cached speech are included as baselines.

It runs the real controller, Kotlin core, `ffmpeg` and `pw-play` in a throwaway profile. A local HTTPS proxy answers for `api.elevenlabs.io` with recorded replies, so runs need no key, cost nothing and leave your Wi-Fi alone. Sound goes to a temporary virtual output, which is removed afterwards.

## Build

```sh
./gradlew :linuxApp:bindings:linkReleaseStaticLinuxX64
cmake -S linuxApp -B linuxApp/build/bench -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF -DWINGMATE_BENCHMARKS=ON
cmake --build linuxApp/build/bench --target wingmate-speech-latency-driver
```

Requires PipeWire with `pactl` and `parec`, `ffmpeg`, `espeak-ng` and `openssl`.

## Record ElevenLabs once

```sh
python3 linuxApp/bench/speech_latency.py record --key-file <file containing the key>
python3 linuxApp/bench/speech_latency.py record --stream --key-file <file containing the key>
```

Each sends about 5,000 characters to ElevenLabs with a stock voice and saves the replies and their timing in `~/.cache/wingmate-speech-bench`. The key is only read, never saved. Close other downloads first, because recordings include the speed of your own connection.

The app streams what it speaks, and older versions asked for whole clips, so `run` needs both sets. "Smooth start" is the earliest moment playback could begin without running out of audio later.

## Run

```sh
python3 linuxApp/bench/speech_latency.py run --driver linuxApp/build/bench/wingmate-speech-latency-driver --out /tmp/speech-latency
```

`report.md` holds the fastest, median and slowest times and the median of each step. `runs.json` holds every run. Use `--megabits`, `--delays-ms`, `--runs` and `--long-runs` to change the networks and repeats. `--assume-service-ms 300` tries the benchmark without a recording; those totals do not describe ElevenLabs.

Runs where the app gives up on the service and speaks with the device voice are counted separately and never mixed into the times.

## What it leaves out

- DNS lookups, lost packets and Wi-Fi interference.
- The wake-up time of real speakers and Bluetooth headphones.
- Drawing the Button press. The clock starts when the controller is told to speak.
- Android and iOS. They share the ElevenLabs request but have their own players.
