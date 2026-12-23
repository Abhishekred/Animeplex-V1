#!/usr/bin/env python3
"""Build pinned upstream WASM engine and stage only the Hindi built-in voice assets."""
import hashlib
import json
import pathlib
import shutil
import subprocess
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent
BUILD = ROOT / ".build"
SRC = BUILD / "hima-tts-cpp"
SITE = BUILD / "site"
CPP_REV = "2a5310be358ae92f41437549ef8c3765c51bfb2c"
HF_REV = "767a265cd86cb745284f00f4b0f6d810c7173dc4"
MODEL_URL = "https://animeplex-voice-models.ttest.workers.dev/v1.0.0/"
EXPECTED = "8272d24c6e504fbb9f08a8cd6452234b50bd613183c2e5aaf5fc8e7a84c67ecd"

def run(*args, cwd=None):
    subprocess.run(args, cwd=cwd, check=True)

def download(name, target, expected_size=None):
    if expected_size is not None and target.exists() and target.stat().st_size == expected_size:
        return
    tmp = target.with_suffix(target.suffix + ".part")
    try:
        with urllib.request.urlopen(MODEL_URL + name, timeout=120) as src, tmp.open("wb") as out:
            shutil.copyfileobj(src, out)
        if expected_size is not None and tmp.stat().st_size != expected_size:
            raise ValueError("Size mismatch: " + name)
        tmp.replace(target)
    finally:
        tmp.unlink(missing_ok=True)

def serial_build():
    core = SRC / "src/hima.cpp"
    s = subprocess.check_output(["git","show","HEAD:src/hima.cpp"], cwd=SRC, text=True)
    a = s.index("struct Pool {")
    b = s.index("static inline double now_ms()", a)
    s = s[:a] + """struct Pool {
  int n = 1;
  explicit Pool(int) {}
  void tiles(int64_t nt, const std::function<void(int64_t)>& f, int = 0) {
    ++g_wasm_nested; for(int64_t t=0;t<nt;++t) f(t); --g_wasm_nested;
  }
  void parallel_for(int64_t total, int64_t, const std::function<void(int64_t,int64_t)>& f) { f(0,total); }
};
""" + s[b:]
    core.write_text(s)
    main = SRC / "src/main.cpp"
    s = subprocess.check_output(["git","show","HEAD:src/main.cpp"], cwd=SRC, text=True)
    a = s.index("        std::vector<std::vector<float>> wavs(idx.size());")
    b = s.index("        for (size_t j = 0; j < idx.size(); j++) {",a)
    s = s[:a] + "        auto frames = m.generate_batch(jobs);\n" + s[b:]
    s = s.replace("ct > 0 ? std::move(wavs[j]) : m.decode(frames[j])","m.decode(frames[j])")
    main.write_text(s)
    s = subprocess.check_output(["git","show","HEAD:web/build.sh"], cwd=SRC, text=True)
    s = s.replace(" -pthread "," ").replace("-sDEFAULT_PTHREAD_STACK_SIZE=2MB","")
    s = "\n".join(x for x in s.splitlines() if "-sPTHREAD_POOL_SIZE=" not in x)+"\n"
    (SRC / "web/build.sh").write_text(s)
    run("bash","web/build.sh",cwd=SRC)

def patch_worker(w):
    w = w.replace("const threads = Math.max(1, Math.min(8, (navigator.hardwareConcurrency || 4) - 1));","const threads = 1;")
    a = w.index("async function opfs()")
    b = w.index("// ---- download:",a)
    w = w[:a] + (ROOT/"pack-cache.js").read_text()+"\n"+w[b:]
    a = w.index("async function fetchStreams(")
    b = w.index("// rebuild the exact model",a)
    w = w[:a] + (ROOT/"pack-resume.js").read_text()+"\n"+w[b:]
    a = w.index("async function ensure(file)")
    b = w.index("self.onmessage =",a)
    w = w[:a]+(ROOT/"pack-load.js").read_text()+"\n"+w[b:]
    old = "    const M = await engine();\n    if (q.type"
    if old not in w:
        raise ValueError("Worker protocol changed")
    w = w.replace(old,'''    if (q.type === "export-pack") {
      const f=(await getManifest()).files["hi-voices.bin"];
      if(!f||f.sha256!==PINNED["hi-voices.bin"])throw Error("Unexpected native pack");
      const bytes=await readPack(f);if(!bytes)throw Error("Download voice pack first");
      post({type:"native-pack",bytes},[bytes.buffer]);return;
    }
    if (q.type === "pack-status" || q.type === "download-pack") {
      const f = (await getManifest()).files["hi-voices.bin"];
      if (q.type === "download-pack") await downloadPack("hi-voices.bin");
      const installed=await hasPack(f);\n      const progress=installed?{saved:0,total:0}:await savedBytes(f,await getManifest());\n      post({type:"pack-status", installed,...progress});
      return;
    }
    const M = await engine();
    if (q.type''',1)
    return w

def main():
    if not shutil.which("em++"):
        raise SystemExit("Activate Emscripten SDK first (em++ must be on PATH).")
    BUILD.mkdir(exist_ok=True)
    if not SRC.exists():
        run("git", "clone", "https://github.com/Prahaladha-Reddy/hima-tts-cpp.git", str(SRC))
    run("git", "checkout", "--detach", CPP_REV, cwd=SRC)
    serial_build()
    models = SITE / "models"
    models.mkdir(parents=True, exist_ok=True)
    for name in ("hima.js", "hima.wasm"):
        shutil.copy2(SRC / "web/out" / name, SITE / name)
    shutil.copy2(SRC / "LICENSE", SITE / "UPSTREAM-LICENSE")
    worker = (SRC / "web/worker.js").read_text().replace("__HF_REV__", HF_REV)
    # The dev lab serves local pieces; Android runtime downloads only pinned model files from the mirror gateway.
    start = worker.index("const MODELS = ")
    end = worker.index(";", start)
    runtime_only = "--runtime-only" in sys.argv
    model_origin = MODEL_URL if runtime_only else "models/"
    worker = worker[:start] + "const MODELS = " + json.dumps(model_origin) + worker[end:]
    if runtime_only:
        worker = worker.replace('fetch(MODELS + "manifest.json")', 'fetch("models/manifest.json")')
    (SITE / "worker.js").write_text(patch_worker(worker))
    for name in ("index.html", "lab.js", "auto.html", "auto.js"):
        shutil.copy2(ROOT / name, SITE / name)
    # The pinned manifest ships with the app build; download endpoints serve only the model bytes.
    shutil.copy2(ROOT / "manifest.json", models / "manifest.json")
    manifest = json.loads((models / "manifest.json").read_text())
    selected = manifest["files"]["hi-voices.bin"]
    if selected["sha256"] != EXPECTED:
        raise ValueError("Unexpected Hindi model revision")
    if runtime_only:
        print("Staged engine and pinned manifest; model downloads on device.")
        return
    for stream in selected["streams"]:
        for piece in manifest["streams"][stream]["pieces"]:
            name = piece["file"]
            if pathlib.Path(name).name != name:
                raise ValueError("Invalid piece filename")
            download(name, models / name, piece["gz"])
    # Upstream worker validates the reconstructed model SHA-256 before use.
    print("Staged at", SITE, "\nRun: python3 serve.py")

if __name__ == "__main__":
    main()
