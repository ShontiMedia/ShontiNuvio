# Hebrew AI dub attribution

The optional Hebrew dub runs on the phone with four models. They are not bundled with the app: they are downloaded
on demand into private app storage, unmodified, pinned to a commit, and every file's size and SHA-256 is verified.

- RenikudPlus (Hebrew pronunciation), Apache-2.0:
  https://huggingface.co/notmax123/RenikudPlus (commit 679c56ca449d41873fb8ff7711ddf7563d28198f)
- BlueV3 / BlueTTS (speech), MIT:
  https://huggingface.co/notmax123/BlueV3-onnx (commit e9fbcd90b01e0f265c176ce00533bb14fc329944)
  Its preset voices are made from speakers of LibriTTS-R, CC BY 4.0: https://www.openslr.org/141/
- 3D-Speaker CAM++ (which lines are the same person), Apache-2.0, Copyright 3D-Speaker (Alibaba):
  https://github.com/modelscope/3D-Speaker, ONNX file from
  https://huggingface.co/csukuangfj/speaker-embedding-models (commit 7829dca2f727a909e19d85983779c16db91a8f98)
- Voice gender classifier (man or woman), MIT, Jaesung Huh:
  https://huggingface.co/JaesungHuh/voice-gender-classifier (commit db1222153bd60337e900be22add7af180452adc0)
  The app holds only its graph (assets/shonti-dub), exported to ONNX; the weights are downloaded.
- The models run with ONNX Runtime, MIT, Copyright (c) Microsoft Corporation: https://github.com/microsoft/onnxruntime
  Its C API header is included in the app's source.
