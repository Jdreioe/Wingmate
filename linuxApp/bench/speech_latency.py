#!/usr/bin/env python3
"""Measure the time from pressing Speak to the first sound, for ElevenLabs on simulated networks.

`record` asks ElevenLabs for each sentence a few times and saves the audio and its timing.
`run` replays those answers to the real Qt controller through a slowed-down local connection, so
hundreds of runs cost nothing and every network sees the same service. See README.md.
"""

import argparse
import array
import asyncio
import collections
import contextlib
import dataclasses
import http.client
import json
import os
import queue
import shutil
import signal
import socket
import ssl
import statistics
import subprocess
import tempfile
import threading
import time
from pathlib import Path

HOST = "api.elevenlabs.io"
MODEL = "eleven_v4_turbo"  # ElevenLabsTtsClient.MODEL_ID
OUTPUT_FORMAT = "mp3_44100_128"  # ElevenLabsTtsClient.synthesize
STORY = (
    "I would like to go outside after lunch, because the weather is nice today and I have not seen my friends since last week. "
    "We usually meet at the cafe by the harbour, where the staff know me and always find a table with enough room for my chair. "
    "Last time we stayed for three hours, talking about films, work and the trip we want to take next summer. "
    "I am hoping we can travel by train, since it is comfortable and I can look out of the window the whole way. "
    "My brother says the hotel near the station has good access. "
    "He called them yesterday and asked about the lift, the bathroom and the width of the doors. "
    "They were friendly and offered to send photographs, so we can decide before we book anything. "
    "If it works out, we will spend two days in the city and one day at the beach. "
    "I want to see the old library, eat something new and buy a present for my mother, who has her birthday in August. "
    "Please help me write down the dates, so that I can tell everyone about the plan this evening."
)
# Named by their approximate length in characters.
SENTENCES = {
    "30": "Can I have some water, please?",
    "120": STORY[:STORY.index(" We usually")],
    "500": STORY[:STORY.index(" He called")],
    "1000": STORY,
}
RECORDINGS = Path(os.environ.get("XDG_CACHE_HOME", Path.home() / ".cache")) / "wingmate-speech-bench"
SINK = "wingmate_speech_bench"
RATE = 48_000
SOUND_LEVEL = 0.005  # about -46 dBFS
SEGMENT = 1448  # bytes of data in one TCP packet
INITIAL_WINDOW = 10 * SEGMENT


# --- The service: recorded or assumed answers ---------------------------------------------------

@dataclasses.dataclass
class Answer:
    """One clip and when the service had each part of it ready, in seconds after the request."""
    audio: bytes
    ready: list[tuple[float, int]]
    leading_silence: float = 0.0


def first_sound(samples: array.array) -> int | None:
    return next((i for i, value in enumerate(samples) if abs(value) > SOUND_LEVEL), None)


def leading_silence(audio: bytes) -> float:
    decoded = subprocess.run(
        ["ffmpeg", "-loglevel", "error", "-i", "pipe:0", "-f", "f32le", "-ac", "1", "-ar", str(RATE), "pipe:1"],
        input=audio, capture_output=True, check=True).stdout
    index = first_sound(array.array("f", decoded))
    if index is None:
        raise SystemExit("A recorded clip is silent. Record it again.")
    return index / RATE


def recorded_answers(directory: Path) -> dict[str, list[Answer]]:
    answers = {}
    for name in SENTENCES:
        answers[name] = [
            Answer(meta.with_suffix(".mp3").read_bytes(), [tuple(part) for part in json.loads(meta.read_text())["ready"]])
            for meta in sorted(directory.glob(f"{name}-*.json"))
        ]
        if not answers[name]:
            raise SystemExit(f"No recorded '{name}' answers in {directory}. Run `record` with and without --stream first, "
                             "or pass --assume-service-ms.")
    return answers


def assumed_answers(service_seconds: float) -> dict[str, list[Answer]]:
    answers = {}
    for name, text in SENTENCES.items():
        wav = subprocess.run(["espeak-ng", "--stdout", text], capture_output=True, check=True).stdout
        mp3 = subprocess.run(
            ["ffmpeg", "-loglevel", "error", "-i", "pipe:0", "-ar", "44100", "-ac", "1", "-b:a", "128k", "-f", "mp3", "pipe:1"],
            input=wav, capture_output=True, check=True).stdout
        answers[name] = [Answer(mp3, [(service_seconds, len(mp3))])]
    return answers


def earliest_smooth_start(ready: list[tuple[float, int]]) -> float:
    """When playback could start, in seconds after the request, without ever waiting for a later part."""
    byte_rate = int(OUTPUT_FORMAT.rsplit("_", 1)[1]) * 1000 / 8
    start, received = 0.0, 0
    for at, size in ready:
        start = max(start, at - received / byte_rate)
        received += size
    return start


def record(args: argparse.Namespace) -> None:
    directory = args.recordings / "stream" if args.stream else args.recordings
    key = args.key_file.read_text().strip()
    directory.mkdir(parents=True, exist_ok=True)
    started = time.monotonic()
    socket.create_connection((HOST, 443), timeout=10).close()
    round_trip = time.monotonic() - started
    connection = http.client.HTTPSConnection(HOST, timeout=30)
    connection.connect()

    def request(method: str, path: str, body: dict | None = None) -> http.client.HTTPResponse:
        connection.request(method, path, json.dumps(body) if body else None,
                           {"xi-api-key": key, "Content-Type": "application/json", "Accept": "*/*"})
        response = connection.getresponse()
        if response.status != 200:
            raise SystemExit(f"ElevenLabs answered HTTP {response.status} to {path.split('?')[0].rsplit('/', 1)[0]}")
        return response

    # A stock voice, so nobody's personal voice is saved on disk.
    voices = json.loads(request("GET", "/v2/voices?page_size=100&voice_type=default").read())["voices"]
    if not voices:
        raise SystemExit("This ElevenLabs account has no stock voices to record with.")
    voice = voices[0]["voice_id"]
    for name, text in SENTENCES.items():
        for take in range(args.takes):
            started = time.monotonic()
            response = request("POST", f"/v1/text-to-speech/{voice}{'/stream' if args.stream else ''}?output_format={OUTPUT_FORMAT}", {
                "text": text, "model_id": MODEL, "language_code": "en", "voice_settings": {"speed": 1.0}})
            audio, ready = b"", []
            while part := response.read1(65536):
                audio += part
                # Taking the round trip off leaves the service's own time.
                ready.append((max(0.0, time.monotonic() - started - round_trip), len(part)))
            stem = directory / f"{name}-{take:02}"
            stem.with_suffix(".mp3").write_bytes(audio)
            stem.with_suffix(".json").write_text(json.dumps({"ready": ready, "round_trip": round_trip}))
            print(f"{name} {take + 1}/{args.takes}: first part {ready[0][0] * 1000:.0f} ms, "
                  f"smooth start {earliest_smooth_start(ready) * 1000:.0f} ms, all {ready[-1][0] * 1000:.0f} ms, "
                  f"{len(ready)} parts, silence {leading_silence(audio) * 1000:.0f} ms, {len(audio) / 1000:.0f} kB")


# --- The network --------------------------------------------------------------------------------

@dataclasses.dataclass(frozen=True)
class Network:
    megabits: float
    round_trip: float  # seconds


class FakeElevenLabs:
    """A proxy that answers for api.elevenlabs.io itself, over a connection as slow as [network]."""

    def __init__(self, certificate: Path, whole: dict[str, list[Answer]], streamed: dict[str, list[Answer]]) -> None:
        self.network = Network(1000, 0)
        self.keep_connection = True
        self.instant = False
        self.whole = whole
        self.streamed = streamed
        self.next_answer = collections.Counter()
        self.marks: dict[str, float] = {}
        self.last_answer: Answer | None = None
        self.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        self.tls.load_cert_chain(certificate)
        self.loop = asyncio.new_event_loop()
        threading.Thread(target=self.loop.run_forever, daemon=True).start()
        self.port = asyncio.run_coroutine_threadsafe(self._listen(), self.loop).result(10)

    async def _listen(self) -> int:
        service = await asyncio.start_server(self._serve, "127.0.0.1", 0, ssl=self.tls)
        self.service_port = service.sockets[0].getsockname()[1]
        proxy = await asyncio.start_server(self._relay, "127.0.0.1", 0)
        return proxy.sockets[0].getsockname()[1]

    async def _relay(self, app_in: asyncio.StreamReader, app_out: asyncio.StreamWriter) -> None:
        with contextlib.suppress(ConnectionError, asyncio.IncompleteReadError):
            self.marks["connect"] = time.time()
            # SOCKS5. Behind an HTTP proxy, Ktor holds a streamed reply back until it is complete.
            await app_in.readexactly((await app_in.readexactly(2))[1])
            app_out.write(b"\x05\x00")
            await app_in.readexactly(4)
            host = await app_in.readexactly((await app_in.readexactly(1))[0])
            await app_in.readexactly(2)
            allowed = host.decode() == HOST
            await asyncio.sleep(self.network.round_trip)  # TCP handshake
            app_out.write(b"\x05" + (b"\x00" if allowed else b"\x02") + b"\x00\x01" + bytes(6))
            if not allowed:
                return app_out.close()
            service_in, service_out = await asyncio.open_connection("127.0.0.1", self.service_port)
            # When either side hangs up, nothing still on its way may count towards the next run.
            ways = [asyncio.create_task(self._slow(app_in, service_out, False)), asyncio.create_task(self._slow(service_in, app_out, True))]
            await asyncio.wait(ways, return_when=asyncio.FIRST_COMPLETED)
            for way in ways:
                way.cancel()
            app_out.close()
            service_out.close()

    async def _slow(self, source: asyncio.StreamReader, target: asyncio.StreamWriter, to_app: bool) -> None:
        """Forwards packets at the simulated bandwidth and delay, with TCP's gradual start."""
        arrivals: asyncio.Queue = asyncio.Queue()

        async def deliver() -> None:
            with contextlib.suppress(ConnectionError):
                while item := await arrivals.get():
                    arrives, data, replying = item
                    await asyncio.sleep(arrives - time.monotonic())
                    target.write(data)
                    if to_app and replying:
                        self.marks.setdefault("first_byte", time.time())
                        if len(data) > 100:  # not the end-of-connection notice
                            self.marks["last_byte"] = time.time()
                target.close()

        async with asyncio.TaskGroup() as tasks:
            tasks.create_task(deliver())
            await self._send(source, arrivals)

    async def _send(self, source: asyncio.StreamReader, arrivals: asyncio.Queue) -> None:
        link_free = window = in_flight = 0
        unacknowledged: collections.deque = collections.deque()
        with contextlib.suppress(ConnectionError):
            while data := await source.read(SEGMENT):
                now = time.monotonic()
                if not window or now - link_free > max(0.2, 2 * self.network.round_trip):
                    window = INITIAL_WINDOW  # Linux also restarts after a quiet period
                while True:
                    while unacknowledged and unacknowledged[0][0] <= time.monotonic():
                        size = unacknowledged.popleft()[1]
                        in_flight -= size
                        window += size
                    if in_flight + len(data) <= window:
                        break
                    await asyncio.sleep(unacknowledged[0][0] - time.monotonic())
                link_free = max(time.monotonic(), link_free) + len(data) * 8 / (self.network.megabits * 1e6)
                arrives = link_free + self.network.round_trip / 2
                arrivals.put_nowait((arrives, data, "replying" in self.marks))
                unacknowledged.append((arrives + self.network.round_trip / 2, len(data)))
                in_flight += len(data)
        arrivals.put_nowait(None)

    async def _serve(self, source: asyncio.StreamReader, target: asyncio.StreamWriter) -> None:
        with contextlib.suppress(ConnectionError, asyncio.IncompleteReadError, ssl.SSLError):
            while True:
                head = (await source.readuntil(b"\r\n\r\n")).decode()
                fields = dict(line.lower().split(": ", 1) for line in head.split("\r\n")[1:] if ": " in line)
                body = await source.readexactly(int(fields.get("content-length", 0)))
                path = head.split()[1]
                if path.startswith("/v1/text-to-speech/"):
                    received = time.monotonic()
                    marks = self.marks  # a late answer must not mark a later run
                    marks["request"] = time.time()
                    text = json.loads(body)["text"]
                    name = next(name for name, sentence in SENTENCES.items() if sentence == text)
                    if path.partition("?")[0].endswith("/stream"):
                        marks["streaming"] = time.time()
                        options = self.streamed[name]
                    else:
                        options = self.whole[name]
                    answer = options[self.next_answer[name] % len(options)]
                    self.next_answer[name] += 1
                    self.last_answer = answer
                    self._head(target, "audio/mpeg", len(answer.audio))
                    sent = 0
                    for index, (ready, size) in enumerate(answer.ready):
                        await asyncio.sleep(0 if self.instant else received + ready - time.monotonic())
                        if target.is_closing():
                            return  # the app gave up
                        if index == 0:
                            marks["replying"] = time.time()
                            target.write(self.pending_head)
                        target.write(answer.audio[sent:sent + size])
                        sent += size
                    await target.drain()
                else:
                    reply = json.dumps({"voices": [{"voice_id": "bench", "name": "Bench"}], "character_count": 0, "character_limit": 1}).encode()
                    self._head(target, "application/json", len(reply))
                    target.write(self.pending_head + reply)
                if not self.keep_connection:
                    return target.close()

    def _head(self, target: asyncio.StreamWriter, kind: str, size: int) -> None:
        self.pending_head = (f"HTTP/1.1 200 OK\r\nContent-Type: {kind}\r\nContent-Length: {size}\r\n"
                             f"Connection: {'keep-alive' if self.keep_connection else 'close'}\r\n\r\n").encode()


# --- The app and what it plays ------------------------------------------------------------------

class SilentSpeaker:
    """A virtual output nobody hears. Reports when sound starts on it."""

    def __enter__(self) -> "SilentSpeaker":
        self.module = subprocess.run(
            ["pactl", "load-module", "module-null-sink", f"sink_name={SINK}", f"rate={RATE}"],
            capture_output=True, text=True, check=True).stdout.strip()
        self.capture = subprocess.Popen(
            ["parec", f"--device={SINK}.monitor", "--raw", "--format=float32le", "--channels=1", f"--rate={RATE}", "--latency-msec=5"],
            stdout=subprocess.PIPE)
        self.sounds: queue.Queue = queue.Queue()
        self.last_sound = 0.0
        threading.Thread(target=self._listen, daemon=True).start()
        return self

    def _listen(self) -> None:
        while block := os.read(self.capture.stdout.fileno(), 4096):
            now = time.time()
            samples = array.array("f", block[:len(block) // 4 * 4])
            index = first_sound(samples)
            if index is None:
                continue
            began = now - (len(samples) - index) / RATE
            if began - self.last_sound > 0.15:
                self.sounds.put(began)
            self.last_sound = now

    def wait_quiet(self) -> None:
        while time.time() - self.last_sound < 0.3:
            time.sleep(0.02)
        while not self.sounds.empty():
            self.sounds.get()

    def __exit__(self, *_: object) -> None:
        self.capture.terminate()
        subprocess.run(["pactl", "unload-module", self.module], check=True)


class App:
    """The Qt controller in a throwaway profile. It knows only the fake service and the silent speaker."""

    def __init__(self, driver: Path, directory: Path, certificate: Path, port: int) -> None:
        tools = directory / "tools"
        tools.mkdir()
        self.tool_log = directory / "tools.log"
        for tool in ("ffmpeg", "espeak-ng", "pw-play"):
            real = shutil.which(tool)
            if not real:
                raise SystemExit(f"{tool} is not installed")
            run = f'exec "{real}" "$@"' if tool == "pw-play" else f'"{real}" "$@"; code=$?; echo "{tool}-end $EPOCHREALTIME" >> "$BENCH_LOG"; exit $code'
            wrapper = tools / tool
            wrapper.write_text(f'#!/bin/bash\nexport LC_ALL=C\necho "{tool} $EPOCHREALTIME" >> "$BENCH_LOG"\n{run}\n')
            wrapper.chmod(0o700)
        environment = {name: value for name, value in os.environ.items() if not name.lower().endswith("_proxy")}
        environment |= {
            "PATH": f"{tools}:{os.environ['PATH']}", "BENCH_LOG": str(self.tool_log), "LC_ALL": "C.UTF-8",
            "HTTPS_PROXY": f"socks5h://127.0.0.1:{port}", "HTTP_PROXY": f"socks5h://127.0.0.1:{port}",
            "CURL_CA_BUNDLE": str(certificate), "PIPEWIRE_NODE": SINK, "QT_QPA_PLATFORM": "offscreen",
            "DBUS_SESSION_BUS_ADDRESS": "unix:path=/nonexistent",  # never the real wallet or a running Wingmate
        }
        profile = directory / "profile"
        profile.mkdir()
        self.process = subprocess.Popen([driver, profile], env=environment, text=True, bufsize=1,
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        self.answers: queue.Queue = queue.Queue()
        threading.Thread(target=self._listen, daemon=True).start()
        self.wait_for("ready")

    def _listen(self) -> None:
        for line in self.process.stdout:
            self.answers.put(line.strip())
        self.answers.put(None)

    def send(self, command: str) -> None:
        self.process.stdin.write(command + "\n")

    def wait_for(self, prefix: str) -> str:
        while True:
            answer = self.answers.get(timeout=30)
            if answer is None or answer.startswith("failed "):
                raise SystemExit(f"The app stopped: {answer or 'no answer'}")
            if answer.startswith(prefix):
                return answer.removeprefix(prefix).strip()

    def tools_used(self) -> dict[str, float]:
        if not self.tool_log.exists():
            return {}
        return {name: float(at) for name, at in (line.split() for line in self.tool_log.read_text().splitlines())}

    def close(self) -> None:
        self.process.stdin.close()
        try:
            self.process.wait(10)
        except subprocess.TimeoutExpired:
            self.process.kill()


# --- Measuring ----------------------------------------------------------------------------------

def certificates(directory: Path) -> tuple[Path, Path]:
    """A throwaway authority that only the benchmarked process trusts."""
    def openssl(*command: str) -> None:
        subprocess.run(["openssl", *command], cwd=directory, check=True, capture_output=True)
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", "ca.key", "-out", "ca.pem", "-days", "2", "-subj", "/CN=Wingmate bench")
    openssl("req", "-newkey", "rsa:2048", "-nodes", "-keyout", "server.key", "-out", "server.csr", "-subj", f"/CN={HOST}")
    (directory / "names").write_text(f"subjectAltName=DNS:{HOST}\n")
    openssl("x509", "-req", "-in", "server.csr", "-CA", "ca.pem", "-CAkey", "ca.key", "-days", "2", "-extfile", "names", "-out", "server.crt")
    server = directory / "server.pem"
    server.write_text((directory / "server.key").read_text() + (directory / "server.crt").read_text())
    return directory / "ca.pem", server


def speak_once(app: App, speaker: SilentSpeaker, service: FakeElevenLabs, sentence: str, source: str) -> dict[str, float]:
    """Presses Speak once. Returns how long each step took in milliseconds.

    When the app gives up on the service and uses the device voice, there is only the time that took.
    """
    speaker.wait_quiet()
    app.tool_log.unlink(missing_ok=True)
    service.marks = {}
    app.send(f"speak {SENTENCES[sentence]}")
    tap = float(app.wait_for("tap"))
    try:
        sound = speaker.sounds.get(timeout=60)
    except queue.Empty:
        raise SystemExit(f"No sound within 60 s ({source}, {sentence}). Steps seen: {service.marks} {app.tools_used()}") from None
    tools, marks = app.tools_used(), service.marks
    app.send("stop")

    asked_service = "request" in marks
    if source == "service" and "espeak-ng" in tools:
        # The app can also fail right after an earlier timeout, before it even connects.
        return {"gave up" if asked_service else "failed at once": (sound - tap) * 1000}
    if ("espeak-ng" in tools) != (source == "device") or asked_service != (source == "service"):
        raise SystemExit(f"Expected {source} speech, but the app took another path: {marks} {tools}")
    points = [("app" if "connect" in marks or not asked_service else "app and send", tap)]
    if asked_service:
        points += [("connect and send", marks["connect"])] if "connect" in marks else []
        points += [("service and reply", marks["request"])]
        points += ([("start decoder", marks["first_byte"])] if "streaming" in marks else
                   [("download", marks["first_byte"]), ("save and queue", marks["last_byte"])])
    if source == "device":
        points += [("synthesize", tools["espeak-ng"]), ("start player", tools["espeak-ng-end"])]
    if "streaming" in marks:
        points += [("start player", tools["ffmpeg"])]
    elif "ffmpeg" in tools:
        points += [("convert to WAV", tools["ffmpeg"]), ("start player", tools["ffmpeg-end"])]
    points += [("play to first sound", tools["pw-play"]), ("", sound)]
    steps = {name: (after - at) * 1000 for (name, at), (_, after) in zip(points, points[1:])}
    steps["total"] = (sound - tap) * 1000
    if source != "device":
        silence = service.last_answer.leading_silence * 1000
        steps["play to first sound"] -= silence
        steps["silence in the clip"] = silence
    return steps


def milliseconds(values: list[float]) -> str:
    if not values:
        return "– | – | –"
    return " | ".join(f"{value:.0f}" for value in (min(values), statistics.median(values), max(values)))


def outcome(runs: list[dict], name: str) -> list[float]:
    return [run[name] for run in runs if name in run]


def report(results: list[dict]) -> str:
    lines = ["Milliseconds from Speak to the first sound. \"Gave up\" counts runs where the app used the device voice after "
             "its own time limit, and \"failed at once\" runs where it did so without contacting the service.", "",
             "| Speech | Characters | Connection | Mbit/s | Delay ms | Fastest | Median | Slowest | Gave up | Failed at once |",
             "|---|---|---|---|---|---|---|---|---|---|"]
    for result in results:
        runs = result["runs"]
        gave_up = outcome(runs, "gave up")
        late = f"{len(gave_up)} of {len(runs)}" + (f", after {statistics.median(gave_up):.0f} ms" if gave_up else "")
        lines.append("| {source} | {sentence} | {connection} | {megabits} | {delay} | ".format(**result)
                     + f"{milliseconds(outcome(runs, 'total'))} | {late} | {len(outcome(runs, 'failed at once'))} of {len(runs)} |")
    lines += ["", "Median milliseconds per step:", ""]
    for result in results:
        runs = [run for run in result["runs"] if "total" in run]
        if not runs:
            continue
        medians = ", ".join(f"{step} {statistics.median(run.get(step, 0) for run in runs):.0f}" for step in runs[0] if step != "total")
        lines.append("- {source} {sentence} {connection} {megabits} Mbit/s {delay} ms: ".format(**result) + medians)
    return "\n".join(lines) + "\n"


def run(args: argparse.Namespace) -> None:
    assumed = args.assume_service_ms is not None
    if assumed:
        whole = streamed = assumed_answers(args.assume_service_ms / 1000)
    else:
        whole, streamed = recorded_answers(args.recordings), recorded_answers(args.recordings / "stream")
    for answer in (answer for answers in (whole, streamed) for options in answers.values() for answer in options):
        answer.leading_silence = leading_silence(answer.audio)
    results = []
    signal.signal(signal.SIGTERM, lambda *_: exit(1))  # so the virtual output is removed

    with tempfile.TemporaryDirectory(prefix="wingmate-bench-") as temporary, SilentSpeaker() as speaker:
        directory = Path(temporary)
        authority, certificate = certificates(directory)
        service = FakeElevenLabs(certificate, whole, streamed)
        app = App(args.driver.resolve(), directory, authority, service.port)

        def measure(source: str, sentence: str, connection: str = "–", megabits: float | str = "–", delay: float | str = "–") -> None:
            speak_once(app, speaker, service, sentence, source)  # settles the connection or cache
            count = args.runs if len(SENTENCES[sentence]) < 200 else args.long_runs
            runs = [speak_once(app, speaker, service, sentence, source) for _ in range(count)]
            results.append({"source": source, "sentence": sentence, "connection": connection, "megabits": megabits, "delay": delay, "runs": runs})
            print(f"{source} {sentence} {connection} {megabits} Mbit/s {delay} ms: "
                  f"fastest, median, slowest {milliseconds(outcome(runs, 'total'))}", flush=True)

        try:
            for sentence in SENTENCES:
                measure("device", sentence)
            app.send("key bench")
            app.wait_for("voice elevenlabs|bench")
            app.send("engine ELEVENLABS")
            app.wait_for("voice elevenlabs|bench")
            for sentence in SENTENCES:
                service.instant = True  # fills the cache even where the app would normally give up
                speak_once(app, speaker, service, sentence, "service")
                service.instant = False
                measure("cached", sentence)
            app.send("cache off")
            time.sleep(1)
            app.send("clear")
            time.sleep(1)
            for connection in ("new", "kept open"):
                service.keep_connection = connection == "kept open"
                for sentence in SENTENCES:
                    for megabits in args.megabits:
                        for delay in args.delays_ms:
                            service.network = Network(megabits, delay / 1000)
                            measure("service", sentence, connection, megabits, delay)
        finally:
            app.close()
            if results:
                args.out.mkdir(parents=True, exist_ok=True)
                (args.out / "runs.json").write_text(json.dumps({"assumed_service_ms": args.assume_service_ms, "results": results}, indent=1))
                heading = f"Service time was assumed to be {args.assume_service_ms:.0f} ms, not measured.\n\n" if assumed else ""
                (args.out / "report.md").write_text(heading + report(results))
                print(f"Saved {args.out / 'report.md'}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--recordings", type=Path, default=RECORDINGS, help="where recorded answers live")
    commands = parser.add_subparsers(required=True)
    recorder = commands.add_parser("record", help="save real ElevenLabs answers (uses credits)")
    recorder.add_argument("--key-file", type=Path, required=True)
    recorder.add_argument("--takes", type=int, default=3)
    recorder.add_argument("--stream", action="store_true",
                          help="record the streaming endpoint, which the app uses when it speaks")
    recorder.set_defaults(action=record)
    runner = commands.add_parser("run", help="measure the app against saved answers")
    runner.add_argument("--driver", type=Path, required=True, help="wingmate-speech-latency-driver")
    runner.add_argument("--out", type=Path, required=True, help="directory for report.md and runs.json")
    runner.add_argument("--runs", type=int, default=9)
    runner.add_argument("--long-runs", type=int, default=3, help="runs per network for texts over 200 characters")
    runner.add_argument("--megabits", type=float, nargs="+", default=[10, 5, 1, 0.25])
    runner.add_argument("--delays-ms", type=float, nargs="+", default=[20, 100, 300], help="round-trip delays")
    runner.add_argument("--assume-service-ms", type=float, help="use offline speech and this service time instead of recordings")
    runner.set_defaults(action=run)
    args = parser.parse_args()
    args.action(args)


if __name__ == "__main__":
    main()
