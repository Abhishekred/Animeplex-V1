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
MODEL_URL = "https://huggingface.co/Prahaladha/hima-tts-web/resolve/" + HF_REV + "/"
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

def main():
    if not shutil.which("em++"):
        raise SystemExit("Activate Emscripten SDK first (em++ must be on PATH).")
    BUILD.mkdir(exist_ok=True)
    if not SRC.exists():
        run("git", "clone", "https://github.com/Prahaladha-Reddy/hima-tts-cpp.git", str(SRC))
    run("git", "checkout", "--detach", CPP_REV, cwd=SRC)
    run("bash", "web/build.sh", cwd=SRC)
    models = SITE / "models"
    models.mkdir(parents=True, exist_ok=True)
    for name in ("hima.js", "hima.wasm"):
        shutil.copy2(SRC / "web/out" / name, SITE / name)
    shutil.copy2(SRC / "LICENSE", SITE / "UPSTREAM-LICENSE")
    worker = (SRC / "web/worker.js").read_text().replace("__HF_REV__", HF_REV)
    # The lab deliberately serves all model pieces locally; no speech text or runtime
    # model download goes to an outside origin.
    start = worker.index("const MODELS = ")
    end = worker.index(";", start)
    runtime_only = "--runtime-only" in sys.argv
    model_origin = MODEL_URL if runtime_only else "models/"
    worker = worker[:start] + "const MODELS = " + json.dumps(model_origin) + worker[end:]
    if runtime_only:
        worker = worker.replace('fetch(MODELS + "manifest.json")', 'fetch("models/manifest.json")')
    (SITE / "worker.js").write_text(worker)
    for name in ("index.html", "lab.js"):
        shutil.copy2(ROOT / name, SITE / name)
    download("manifest.json", models / "manifest.json")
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
