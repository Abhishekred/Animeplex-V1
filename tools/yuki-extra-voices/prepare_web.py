"""Build-time, pinned source/runtime installation. No model weights or credentials."""
import hashlib, json, pathlib, shutil, os, tarfile, urllib.request, zipfile
ROOT=pathlib.Path(__file__).resolve().parents[2]
HERE=pathlib.Path(__file__).resolve().parent
DST=ROOT/'android/app/src/main/assets/yuki_extra'
DST.mkdir(parents=True,exist_ok=True)
shutil.copytree(HERE/'site',DST,dirs_exist_ok=True)
def get(url,digest):
    cache=os.environ.get("YUKI_PREP_CACHE")
    cached=pathlib.Path(cache)/digest if cache else None
    if cached and cached.is_file():data=cached.read_bytes()
    else:data=urllib.request.urlopen(url,timeout=120).read()
    assert hashlib.sha256(data).hexdigest()==digest,url
    return data
def put(path,data):
    p=DST/path;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(data)
# Pinned npm archive digests; select package runtime files only.
NPM={
    'phonon-tts-0.10.2':('https://registry.npmjs.org/phonon-tts/-/phonon-tts-0.10.2.tgz','7ac66c7dc71baf0c87729e017dfeb8cda5c98be168f14bb6e19f87308bde66c3'),
    'onnxruntime-web-1.20.1':('https://registry.npmjs.org/onnxruntime-web/-/onnxruntime-web-1.20.1.tgz','0a38facf0672dfaaeaf352e8a9f44533732b60b4af93b9dd507fe7c2d2be437b'),
    'pyodide-0.26.4':('https://registry.npmjs.org/pyodide/-/pyodide-0.26.4.tgz','04c2d423c77ec87025d2a61e7d82fe00355a8f24471d60e012da5b3731e32ea5'),
    'fflate-0.8.2':('https://registry.npmjs.org/fflate/-/fflate-0.8.2.tgz','61fd5061e2fc8e5e3e3129f7f2fec7bd78a313e1bf4becbf1cc1cc9998d141dc')
}
import io
for name,(url,digest) in NPM.items():
    with tarfile.open(fileobj=io.BytesIO(get(url,digest)),mode='r:gz') as t:
        for m in t.getmembers():
            if not m.isfile():continue
            f=m.name.removeprefix('package/')
            dest=None
            if name.startswith('phonon') and (f.endswith(('.js','.wasm')) or f.startswith('LICENSE') or f=='THIRD_PARTY_LICENSES.md'):
                dest='vendor/phonon/'+f
            elif name.startswith('onnx') and f in ('dist/ort.wasm.min.mjs','dist/ort-wasm-simd-threaded.mjs','dist/ort-wasm-simd-threaded.wasm'):
                dest='mithi/vendor/ort/'+f.removeprefix('dist/')
            elif name.startswith('pyodide') and f in ('pyodide.mjs','pyodide.asm.js','pyodide.asm.wasm','python_stdlib.zip','pyodide-lock.json'):
                dest='mithi/vendor/pyodide/'+f
            elif name.startswith('fflate') and f in ('esm/browser.js','LICENSE'):
                dest='vendor/fflate.mjs' if f.endswith('.js') else 'vendor/fflate-LICENSE'
            if dest:put(dest,t.extractfile(m).read())
# Pyodide regex wheel from lockfile, local only.
lock=json.loads((DST/'mithi/vendor/pyodide/pyodide-lock.json').read_text())
regex=lock['packages']['regex']
put('mithi/vendor/pyodide/'+regex['file_name'],get('https://cdn.jsdelivr.net/pyodide/v0.26.4/full/'+regex['file_name'],regex['sha256']))
MITHI='https://huggingface.co/spaces/Oomni/mithi-v1-edge-demo/resolve/dcdf741ae787846167245e7b6e78cc39735f689f/'
for f,digest in {
    "decoder_worker.mjs":"d41edb9d9a36209d514d81022418922e800a1d186e67c87a2e5d3f4b176cf8a0",
    "engine.mjs":"a1edcbfc67c3e74b4d479fee05b0167369a91f105833a5d8867ef14c3a55038a",
    "espeak_g2p.mjs":"295da3b36de81df971c456b0523117b7d0ef31710a5f2b4660759f40ceeeebca",
    "mithi_en.zip":"a3d205b89d8ab5abaace1767b0c3fcd62ac2c031fe215f138e635c90c80f0cc9",
    "mithi_py.zip":"31372ac7e714a9acc65cc2401cef6da96f0e8f8e78371bb41637c65e4479ef1b",
    "vendor/espeak/COPYING":"8ceb4b9ee5adedde47b31e975c1d90c73ad27b6b165a1dcd80c7c545eb65b903",
    "vendor/espeak/espeak-ng.data":"ad1736596d8a9ca81bfbb3dc67b7132a284d6f86cfcef5a86c9a47463441c513",
    "vendor/espeak/espeak-ng.js":"c5ee6ad2caa4d5b7510698a657abd8ff389ef8488ec584daded4527649f4daf6",
    "worker.mjs":"1ce8ff329a3e73f2c76e748d8e1ff37e1e91d63e9b1eb84dc3460e25c8416c56",
}.items():
    data=get(MITHI+f,digest)
    if f=='worker.mjs':
        s=data.decode()
        for old,new in [
            ('"https://cdn.jsdelivr.net/pyodide/v0.26.4/full/"','new URL("./vendor/pyodide/",import.meta.url).href'),
            ('"https://cdn.jsdelivr.net/npm/onnxruntime-web@1.20.1/dist/ort-wasm-simd-threaded.wasm"','here("./vendor/ort/ort-wasm-simd-threaded.wasm")'),
            ('try{cache=await caches.open("mithi-v1-edge-2")}catch{}',''),
        ]:
            assert s.count(old)==1,old
            s=s.replace(old,new)
        data=s.encode()
    put('mithi/'+f,data)
# Laghu frontend, checked against official tokenizer after upstream normalization.
LAGHU='https://huggingface.co/Abhay2310/laghu-tts-7m-hindi/resolve/c9e4514c59f7051a61da289135a21b661f98c73a/'
with zipfile.ZipFile(DST/'laghu_frontend.zip','w',zipfile.ZIP_DEFLATED) as z:
    for f,digest in {
        "devanagari_text.py":"2022ada768e8651b9df55c80d4554a68abcde673b36d9ddea381fcc371cbcd00",
        "hindi_numbers.py":"510b96e9bed0eeaf5dbf7429fb0f3ba740e70e428250b142a4e01b2ea94f2325",
        "spelling_map.py":"b3af2385b7251be4c03fccc1a9f379ea64fbf27ba41d2b360159f5115e18c4a5",
        "text_chunking.py":"1f8c54a35b26feedb846aecbc8634afd0003e5b8f0deff03e9a7066c8b4b7040",
        "LICENSE-CODE":"c0946d67a69dbf742af371f8cf233590b260ef177231369d83e8478fdf1951b6",
        "LICENSE_pocket_tts":"23f18e03dc49df91622fe2a76176497404e46ced8a715d9d2b67a7446571cca3",
    }.items():
        z.writestr(f,get(LAGHU+f,digest))
    with zipfile.ZipFile(DST/'mithi/mithi_py.zip') as source:
        z.writestr('spm_unigram.py',source.read('mithi_tts/spm_unigram.py'))
    z.write(HERE/'laghu_frontend.py','laghu_frontend.py')
# Licenses and attribution for vendored runtime; no gated files.
put('NOTICE.txt',b'Phonon: gradium-ai/xn-ptts runtime, MIT/Apache-2.0; model CC BY-NC 4.0, separate private import.\nMithi: Oomni/mithi-v1-edge-demo Apache-2.0; eSpeak NG GPL-3.0.\nLaghu: Abhay2310/laghu-tts-7m-hindi code MIT; model CC BY 4.0; Kyutai Pocket TTS MIT.\nONNX Runtime: Microsoft MIT; Pyodide MPL-2.0; fflate MIT.\n')

# Publicly licensed adult Hindi voice conditioning embeddings (not the gated checkpoint).
VOICE_BASE='https://huggingface.co/gradium/phonon-voices/resolve/6eb682034a8b7ddf8b0cc14664975b93f1bcb403/voices/'
put('vendor/phonon-voices/neha.safetensors',get(VOICE_BASE+'SQgpIzX5a9SGAWKG.safetensors','739dbd35afca366cec87b9da4ab6393426f145d49682e0c0585eff90f9c7cea0'))
put('vendor/phonon-voices/shreya.safetensors',get(VOICE_BASE+'kZLaGesrIKfpKwyV.safetensors','8f7ffc3bc7c4c924cf93b857cec09eebb7a263c92ca03a32aa666d3d739183ab'))
put('vendor/phonon-voices/NOTICE.txt',b'Gradium phonon-voices, Apache-2.0; revision 6eb682034a8b7ddf8b0cc14664975b93f1bcb403; Neha and Shreya.\n')
