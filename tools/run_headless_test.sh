#!/usr/bin/env bash
set -euo pipefail
REPO=/root/BloodyRoarExtreme-Port
GEN=$REPO/generated/game
RT=$REPO/sdk/runtime
H=$REPO/sdk/harness
OUT=/tmp/br_headless_build
mkdir -p "$OUT/gen" "$OUT/host"

CXX=clang++
JOBS=$(nproc)
BASE="-std=c++20 -fno-strict-aliasing -fsigned-char"
HOST="$BASE -O1 -g -I$REPO/engine -I$REPO/engine/compat -I$RT -I$GEN -I$H -I$H/compat -DXBE_RAW_VERTICES=0 -DXBE_RENDER_THREAD=0"

echo "[1/3] Compiling 32 recompiled partitions with $JOBS jobs..."
export CXX BASE RT GEN OUT REPO
ls "$GEN"/x86_recomp.*.cpp "$GEN"/x86_func_mapping.cpp | xargs -P "$JOBS" -I{} sh -c '
    o="$OUT/gen/$(basename {} .cpp).o"
    [ "$o" -nt {} ] && exit 0
    $CXX $BASE -O1 -g0 -w -I"$RT" -I"$GEN" -I"$REPO/engine/compat" -c {} -o "$o.tmp" && mv "$o.tmp" "$o"
'

echo "[2/3] Compiling runtime + engine + harness..."
RT_SRC=$(ls "$RT"/*/*.cpp | grep -Ev "/runtime/app/|/core/input\.cpp$|/core/log\.cpp$|/gpu/(d3d12|render_thread)\.cpp$|/audio/xaudio2\.cpp$")
HARNESS_SRC="$H/app_headless.cpp $H/null_audio.cpp $H/null_backend.cpp $H/pad_script.cpp $H/reference_renderer.cpp"
ENG_SRC="$REPO/engine/core/config.cpp $REPO/engine/core/logger.cpp $REPO/engine/video/d3d_5233_ext.cpp $REPO/engine/input/game_hooks.cpp $REPO/tools/headless_boot.cpp"

objs=()
for f in $RT_SRC $HARNESS_SRC $ENG_SRC; do
    o="$OUT/host/$(echo "${f#/}" | tr / _).o"
    objs+=("$o")
    if [ ! -f "$o" ] || [ "$f" -nt "$o" ] || [ "$GEN/image_symbols.h" -nt "$o" ]; then
        $CXX $HOST -c "$f" -o "$o" &
        while [ "$(jobs -r | wc -l)" -ge "$JOBS" ]; do sleep 0.1; done
    fi
done
wait

echo "[3/3] Linking br_headless..."
$CXX -o "$OUT/br_headless" "${objs[@]}" "$OUT/gen"/*.o -lpthread -lm
echo "Built: $OUT/br_headless"
