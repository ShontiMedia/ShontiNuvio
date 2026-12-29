# Hebrew AI dub attribution

The optional Hebrew dub runs on the phone with two models. They are not bundled with the app: they are downloaded
on demand into private app storage, unmodified, pinned to a commit, and every file's size and SHA-256 is verified.

- RenikudPlus (Hebrew pronunciation), Apache-2.0:
  https://huggingface.co/notmax123/RenikudPlus (commit 679c56ca449d41873fb8ff7711ddf7563d28198f)
- BlueV3 / BlueTTS (speech), MIT:
  https://huggingface.co/notmax123/BlueV3-onnx (commit e9fbcd90b01e0f265c176ce00533bb14fc329944)
  Its preset voices are made from speakers of LibriTTS-R, CC BY 4.0: https://www.openslr.org/141/
- The models run with ONNX Runtime, MIT, Copyright (c) Microsoft Corporation: https://github.com/microsoft/onnxruntime
  Its C API header is included in the app's source.
