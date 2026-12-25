"""Stage pinned upstream Indic source only; never include weights."""
import pathlib, urllib.request, hashlib
ROOT=pathlib.Path(__file__).resolve().parents[2]
DST=ROOT/'android/app/src/main/cpp/indic_upstream'
DST.mkdir(parents=True,exist_ok=True)
BASE='https://huggingface.co/RL10x/tiny-voca-indic-30m/resolve/87dac47b8a2c3a3f51cdea0c3fbbd5e7a737a311/'
# File digests are checked against the reviewed archive.
for path,digest in {
    "cpp/src/espeak.cpp":"b53dbb0ff76da2b055e93e4e73b916a2f589de437acb9949585f8a594d06c1df",
    "cpp/src/espeak.h":"cf44fe7265f3dfff15e57ecac2e5053ef1fec17ce39bc9e3e3515d4a0165af88",
    "cpp/src/m22_frontend.cpp":"f823e9b68b46a769ea50ff3b0a87b5879c9cc134b8395f670ef96a244775e8cc",
    "cpp/src/m22_frontend.h":"c9bcb6d08fc26a20c82df93d831f7b3be0080c6c4bf1760be1b6333ab880338f",
    "cpp/src/m22_tables.inc":"58723ace56388dc0c482a7eed9c279f2d9b1ade69b9ce528467a18a84cd2fa6c",
    "cpp/src/synth.cpp":"db531cd078bf354d08c09e55f686f718993b27c14a71927c888a3d88b43fbeb8",
    "cpp/src/synth.h":"e4520f928f5a4cb6f3ce662feae8fb0e8feb5ea86d8d5d9efab64d075d44f8cb",
    "cpp/src/tts.cpp":"46fe063aebd13cb277d71ffcb9dbbbd13e700fa379f451c00ff9b2abdf85634f",
    "cpp/src/tts.h":"aa5033cb9fec7cb0709b771f38b7b6cd67e73190035146059e3ed7c2724aa13d",
    "cpp/src/unicode.cpp":"13de5ab98c064fb71952e31035b396192f02ed447065234bec5bf319facf35e3",
    "cpp/src/unicode.h":"bb3f62aac90a44e288ce1880731d189be6761ac92ce326e8701e78dfb6e9f916",
    "cpp/src/unicode_tables.inc":"a829ab5b546bdf1f9bb598a726d3e5d7aeedd180ff8b556197706f58343ed314",
    "LICENSE":"cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
    "NOTICE":"4c072a2780defa0088f72ef8a21a5053539b40486d1f75acfa49c2603cb02aa0",
}.items():
    data=urllib.request.urlopen(BASE+path,timeout=60).read()
    assert hashlib.sha256(data).hexdigest()==digest, path
    (DST/pathlib.Path(path).name).write_bytes(data)
