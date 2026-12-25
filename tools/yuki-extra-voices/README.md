# Optional Yuki voice packs (experimental)
The APK carries runtimes, not weights. Model packs are saved under app-private storage, installed after exact archive SHA-256 checks and an allowlisted extraction. Hima and Tiny Voca Hindi remain unchanged. The selected voice persists per profile. A render failure falls back to the existing phone TTS.

* Tiny Voca Indic 30M: Apache-2.0 engine / CC BY 4.0 weights. Hindi female, eight native emotion styles; English words are normalized into Hindi using the existing normalizer. Other languages are not enabled yet.
* Laghu 7M: MIT engine / CC BY 4.0 weights. Fixed female embedding, local int8 ONNX inference; no voice recording or voice cloning. Natural prosody, not explicit emotion tags.
* Mithi Edge: Apache 2.0; Five Hindi female voices. Browser CPU inference from pinned upstream demo, with all dependencies local. Speed presets are not model emotion labels.
* Phonon 40M Hindi: pinned official runtime, Q8 pack from private release; model license CC BY-NC 4.0. Personal use only, manually import the verified authorized archive. Never expose the gated model through the public gateway. Neha and Shreya are the separately licensed public voice embeddings.

Source revisions and package digests are in the prepare scripts. Runtime and model provenance notices must remain with the distribution. Web runtime uses a random, ephemeral loopback path, with no app user data or third-party network requests permitted. Actual speed depends on device CPU, memory, and WebView version. Preview before activating. Resumable direct ZIP downloads for permissively licensed models use the existing gateway; manual verified ZIP import is also available. No model code is executed from the model ZIP.
