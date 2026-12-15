# Yuki offline voice lab (experimental)
Standalone browser compatibility experiment, not integrated into YukiService or shipped in an APK yet.

Voice choices: Aarohi = Meera; Ira = Sneha; Kavya = Nandini. Meera and Sneha also remain selectable under their original names. Five labels, three unique presets.

Uses the original Hima browser runtime at a pinned source revision and pinned packed Hindi assets. VaniAgent uses the same speaker presets. See https://huggingface.co/VaniAgent/Vani-Hindi-TTS and https://github.com/Prahaladha-Reddy/hima-tts-cpp. No weights are committed; confirm upstream model distribution terms before packaging or public release.

## Test
1. Install/activate Emscripten SDK, Git and Python 3 on a development computer.
2. In this directory run `python3 prepare.py`, then `python3 serve.py`.
3. Open http://127.0.0.1:8792/ in a modern browser. For an Android device connected over USB with debugging explicitly enabled, use `adb reverse tcp:8792 tcp:8792` and open the same URL on the phone. This is a development test only.
4. Select all three unique voices and try Hindi plus mixed English words. Check first and warm generation latency, playback, RAM, cancellation and repeated generation. Disconnect internet (keep USB connection) and repeat. No external TTS endpoint is used.
5. Before Android integration, test WebView's crossOriginIsolated/SharedArrayBuffer, WebAssembly SIMD and pthread support, memory ceiling and app lifecycle. The existing Yuki system TTS, interruption and overlay flow remain unchanged.
6. Future app integration must stage assets on the phone and test with the computer disconnected; this lab alone does not establish standalone Android offline support.

The model setup requires an initial download and build. No cloud VM or paid API is created. Model/engine runtime and Android playback are not yet validated here.

Experimental Android update: single-thread WASM, explicit voice pack download, verified IndexedDB storage. Five labels share one pack. Normal Yuki chat voice is not wired to this lab yet. Device persistence and inference require testing.

Automatic Yuki replies now select the locally downloaded pack by default (Aarohi). In Voice Lab, Use this voice for Yuki saves the choice per profile. Phone TTS remains selectable and is a fallback if model generation fails. A shared loopback origin reuses existing IndexedDB storage; the auto renderer cannot fetch remote page assets. Native MediaPlayer plays locally generated WAV. Test device latency, interruption, profile switching, background playback and airplane mode before release.

Latency experiment: preloads installed model during chat fetch, keeps warm worker between successful replies, and pipelines short phrases into native playback. This is phrase-level pipelining, not frame-level streaming; CPU generation may still be slower than playback. The model, voice presets and pack are unchanged. Measure first audio via YukiVoice first audio ms in logcat. Mock tests validate scheduling and cancellation; phone benchmarks remain required.

Download resume: revision-scoped 1 MiB IndexedDB checkpoints, HTTP Range when accepted, safe per-piece restart/skip when Range is unavailable, checksum before installation, pause/resume UI, and screen lock no longer explicitly cancels downloads. Completed pack keys stay unchanged. Android may suspend network in background; reopen to resume. Checkpoints are deleted after verified installation.

Native ARM64 experiment: the CI workflow builds the upstream NEON C++ core with baseline ARM64 instructions and uses up to four CPU threads for automatic speech. Existing verified IndexedDB pack is copied once into app-private mmap storage (about 124 MB additional disk, no extra network). Native errors before first audio fall back to the same WASM model; the five voice names and old lab are preserved. Native generation uses shorter phrases; quality and real phone latency must be tested. The MIT engine license remains in bundled assets. Model distribution terms still need verification before public release.

Native PCM streaming: model.generate on_frame feeds persistent codec state (2 latent frames initially, then 4); AudioTrack MODE_STREAM receives PCM16 at 24 kHz directly. No temporary WAV on the native path. Installed native pack is prewarmed on service start. Cancellation checks each frame and stops playback. WASM fallback remains for native failures before playback. Existing /chat API returns complete JSON, so AI text streaming is not included yet. Time-to-first-audio and underruns need device measurements; no sub-second guarantee.

Smooth playback: one model speech session per reply, separate PCM producer and consumer, longer internal phrases and adaptive buffering. Stream after a two-second lead when measured generation is fast enough; otherwise buffer the complete reply to avoid repeated starvation. Overall reply mood is used in model mode. Device smoothness and latency need testing. Pack and resume unchanged.
