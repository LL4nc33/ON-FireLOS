#!/usr/bin/env bash
#
# Fetches what ON-FireAI needs for its wake word, which this repository does not hold:
# - sherpa-onnx's Android library (Apache-2.0, onnxruntime MIT, linked in), arm64 only,
#   into onfireai/jni/arm64-v8a/
# - the keyword spotting model "zipformer gigaspeech 3.3M" (Apache-2.0), the small int8
#   files, into onfireai/assets/kws/ (the "mobile" variant does not run with this
#   sherpa-onnx: its encoder expects other chunk sizes)
# - the speech recognition models, NVIDIA stt_de_fastconformer_hybrid_large_pc (German) and
#   parakeet-tdt_ctc-110m (English), both CC-BY-4.0, int8, as converted by sherpa-onnx, into
#   onfireai-asr/ and onfireai-asr-en/ beside onfireai/: not into the app (about 130MB each,
#   too much for the system partition), but for the releases "onfireai-asr-1" and
#   "onfireai-asr-en-1" from which ON-FireAI loads the one it needs once when it is wanted
#   (ModelStore.java lists the files with their SHA-256); their NOTICE stays in the app
# - Silero's voice activity model (MIT, 0.6 MB), into onfireai/assets/vad/: it tells when
#   one has finished speaking, where loudness alone mistook steady noise for a voice
# All are checked against their SHA-256. Without them ON-FireAI builds and works, only
# without a wake word and without speech recognition of its own (a Whisper server then).
#
#   scripts/fetch-onfireai-kws.sh
#
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
app="$here/onfireai"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

LIB_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-v2.0.1-android-static-link-onnxruntime.tar.bz2
LIB_SHA=fe1c9ceffd86770218a1d4bba6b410d6f726b2b8dda6a5488499b05250b53aea
KWS_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2
KWS_SHA=f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a
ASR_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8.tar.bz2
ASR_SHA=73b3cce9f94a19fc04bc54b55abd576b622e3925a84ddd554a95e5984bc11677
ASR_EN_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8.tar.bz2
ASR_EN_SHA=f628312e9fdf8686374cb01a69425c41732529d540860311f16f37cbc32cfe9b
VAD_URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx
VAD_SHA=9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6

fetch() { # url sha file
    curl -fsSL -o "$3" "$1"
    echo "$2  $3" | sha256sum -c - >/dev/null || { echo "checksum mismatch: $1" >&2; exit 1; }
}

fetch "$LIB_URL" "$LIB_SHA" "$tmp/lib.tar.bz2"
fetch "$KWS_URL" "$KWS_SHA" "$tmp/kws.tar.bz2"
fetch "$ASR_URL" "$ASR_SHA" "$tmp/asr.tar.bz2"
fetch "$ASR_EN_URL" "$ASR_EN_SHA" "$tmp/asr-en.tar.bz2"
mkdir -p "$app/assets/vad"
fetch "$VAD_URL" "$VAD_SHA" "$app/assets/vad/silero_vad.onnx"

mkdir -p "$app/jni/arm64-v8a" "$app/assets/kws"
tar -xjf "$tmp/lib.tar.bz2" -C "$tmp" ./jniLibs/arm64-v8a/libsherpa-onnx-jni.so
cp "$tmp/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" "$app/jni/arm64-v8a/"

tar -xjf "$tmp/kws.tar.bz2" -C "$tmp"
m="$tmp/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
cp "$m/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" "$app/assets/kws/encoder.onnx"
cp "$m/decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" "$app/assets/kws/decoder.onnx"
cp "$m/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx" "$app/assets/kws/joiner.onnx"
cp "$m/tokens.txt" "$app/assets/kws/tokens.txt"

mkdir -p "$app/assets/asr"
# Left over from when the model was part of the app.
rm -f "$app/assets/asr/"*.onnx "$app/assets/asr/tokens.txt"

speech() { # archive, folder inside it, folder beside onfireai/, NVIDIA's name for the model
    tar -xjf "$1" -C "$tmp"
    local m="$tmp/$2" asr="$here/$3" f sha
    mkdir -p "$asr"
    for f in encoder decoder joiner; do cp "$m/$f.int8.onnx" "$asr/$f.onnx"; done
    cp "$m/tokens.txt" "$asr/tokens.txt"
    # The app checks each file against what ModelStore.java lists; they must agree.
    for f in encoder.onnx decoder.onnx joiner.onnx tokens.txt; do
        sha=$(sha256sum "$asr/$f" | cut -c1-64)
        grep -q "$sha" "$app/src/org/onfirelos/ai/ModelStore.java" \
            || { echo "$3/$f: $sha is not the one in ModelStore.java" >&2; exit 1; }
    done
    cat > "$asr/NOTICE.txt" <<EOF
Speech recognition model: NVIDIA $4
https://huggingface.co/nvidia/$4
Licensed under CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/).
Converted to ONNX and quantized to int8 by the sherpa-onnx project (k2-fsa).
EOF
}
speech "$tmp/asr.tar.bz2" sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8 \
    onfireai-asr stt_de_fastconformer_hybrid_large_pc
speech "$tmp/asr-en.tar.bz2" sherpa-onnx-nemo-parakeet_tdt_transducer_110m-en-36000-int8 \
    onfireai-asr-en parakeet-tdt_ctc-110m
{ cat "$here/onfireai-asr/NOTICE.txt"; echo; cat "$here/onfireai-asr-en/NOTICE.txt"; } \
    > "$app/assets/asr/NOTICE.txt"
echo "wake word files in $app/jni, $app/assets/kws and $app/assets/vad"
echo "speech recognition models for the releases onfireai-asr-1 and onfireai-asr-en-1 in"
echo "$here/onfireai-asr and $here/onfireai-asr-en"
