#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
repo=${M2_REPO:-$HOME/.m2/repository}
fx=${FX_CLASSIFIER:-mac-aarch64}
platform=${GHOSTTYFX_PLATFORM:-macos-aarch64}
cp=terminal/javafx/target/classes:terminal/common/target/classes:core/vt/target/classes:core/ffm/target/classes:core/natives/target/classes
for mod in base graphics controls; do
  cp="$cp:$repo/org/openjfx/javafx-$mod/27/javafx-$mod-27-$fx.jar"
done
for mod in core "$platform"; do
  cp="$cp:$repo/io/github/vlaaad/ghosttyfx-$mod/0.1.237/ghosttyfx-$mod-0.1.237.jar"
done
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
sources=(benchmarks/{Replay,ScreenReplay,FontCheck,Links}.java)
case ${1:-} in
  --kitty) sources+=(benchmarks/KittyBench.java) ;;
  --kitty-frames) sources+=(benchmarks/KittyFrames.java) ;;
esac
javac -proc:none -cp "$cp" -d "$classes" "${sources[@]}"
main=Replay
flags=(-Dglass.platform=Headless -Dprism.order=sw)
engines="vt ours upstream"
case ${1:-} in
  --kitty)
    main=KittyBench
    engines="ours upstream"
    shift ;;
  --kitty-frames)
    java -Xmx512m --enable-native-access=ALL-UNNAMED "${flags[@]}" -cp "$cp:$classes" KittyFrames
    exit ;;
  --links)
    main=Links
    engines="ours links upstream no-links"
    shift ;;
  --fonts)
    shift
    java --enable-native-access=ALL-UNNAMED "${flags[@]}" -cp "$cp:$classes" FontCheck "$@"
    exit ;;
  --screen|--compare)
    main=ScreenReplay
    flags=(-Dprism.verbose=true)
    if [[ $1 == --compare ]]; then engines=compare; else engines="ours upstream"; fi
    shift ;;
esac
for engine in ${ENGINES:-$engines}; do
  java -Xms256m -Xmx512m --enable-native-access=ALL-UNNAMED "${flags[@]}" \
    -cp "$cp:$classes" "$main" "$engine" "$@"
done
