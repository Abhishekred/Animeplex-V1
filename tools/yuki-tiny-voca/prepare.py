#!/usr/bin/env python3
"""Stage only pinned Tiny Voca engine and normalizer, never model weights."""
import pathlib
import urllib.request
import hashlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
REV = 'e8acd1f7bd063c898f7c4bd9f6f939f256a22597'
BASE = f'https://huggingface.co/RL10x/tiny-voca-hindi/resolve/{REV}/'
CPP = ROOT / 'android/app/src/main/cpp/tiny_voca_upstream'
ASSETS = ROOT / 'android/app/src/main/assets/yuki_tiny_voca'


def stage(source, dest):
    dest.parent.mkdir(parents=True, exist_ok=True)
    with urllib.request.urlopen(BASE + source, timeout=90) as response:
        data = response.read(2_000_000)
    if not data or len(data) >= 2_000_000:
        raise RuntimeError(f'Invalid upstream runtime file: {source}')
    dest.write_bytes(data)
    print(source, hashlib.sha256(data).hexdigest())


if __name__ == '__main__':
    for name in ['tts.cpp', 'tts.h', 'synth.cpp', 'synth.h', 'g2p.cpp', 'g2p.h']:
        stage('cpp/src/' + name, CPP / name)
    stage('web/hindi_norm.js', ASSETS / 'hindi_norm.js')
    stage('LICENSE', ASSETS / 'LICENSE')
    stage('NOTICE', ASSETS / 'NOTICE')
    (ASSETS / 'MODEL-LICENSE.txt').write_text(
        'Tiny Voca Hindi weights: CC BY 4.0; RL10x, trained on AI4Bharat Rasa (CC BY 4.0).\n'
        f'Model source: https://huggingface.co/RL10x/tiny-voca-hindi/tree/{REV}\n'
        'https://creativecommons.org/licenses/by/4.0/\n'
        'Original tiny-voca architecture and code: Muhammed Nazeem, Apache-2.0.\n'
        'ggml runtime: MIT, see GGML-LICENSE. Android integration by AnimePlex.\n', encoding='utf-8')
