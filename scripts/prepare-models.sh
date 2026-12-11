#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "$0")/.." && pwd)"
cache_dir="${QINGTING_MODEL_CACHE:-$project_dir/.model-cache}"
mkdir -p "$cache_dir" "$project_dir/app/libs" "$project_dir/app/src/main/assets/models/asr" "$project_dir/app/src/main/assets/models/tts"
mkdir -p "$project_dir/app/src/main/assets/models/speaker"

verify() {
    local actual
    if command -v sha256sum >/dev/null 2>&1; then
        actual="$(sha256sum "$1" | cut -d ' ' -f 1)"
    else
        actual="$(shasum -a 256 "$1" | cut -d ' ' -f 1)"
    fi
    [[ "$actual" == "$2" ]]
}

fetch() {
    local file="$cache_dir/$1"
    if [[ ! -f "$file" ]] || ! verify "$file" "$3"; then
        curl -fL --retry 3 "$2" -o "$file.part"
        verify "$file.part" "$3" || { echo "Checksum failed: $1" >&2; exit 1; }
        mv "$file.part" "$file"
    fi
}

fetch sherpa-onnx-2.0.4.aar \
    https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar \
    1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc
fetch asr.tar.bz2 \
    https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2 \
    5a2832047ea1f97dd0dc595b816c230c4bafad65cfc0341fa57517cadc50afd0
fetch tts.tar.bz2 \
    https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2 \
    ab468db3a3308cdd861495e0db2f25d79418a0c00639f74944c7cdf5dd8c6ec1
fetch self-speaker.onnx \
    https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx \
    e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25

tar -xjf "$cache_dir/asr.tar.bz2" -C "$cache_dir"
tar -xjf "$cache_dir/tts.tar.bz2" -C "$cache_dir"
cp "$cache_dir/sherpa-onnx-2.0.4.aar" "$project_dir/app/libs/"
cp "$cache_dir/self-speaker.onnx" "$project_dir/app/src/main/assets/models/speaker/model.onnx"
for file in encoder.int8.onnx decoder.onnx joiner.int8.onnx tokens.txt; do
    cp "$cache_dir/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/$file" "$project_dir/app/src/main/assets/models/asr/"
done
for file in model.onnx lexicon.txt tokens.txt phone.fst date.fst number.fst; do
    cp "$cache_dir/vits-icefall-zh-aishell3/$file" "$project_dir/app/src/main/assets/models/tts/"
done
echo 'Verified runtime and models are ready.'
