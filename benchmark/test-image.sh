#!/bin/sh
# Checks the ways an image built from benchmark/Dockerfile can be called: benchmark/test-image.sh [IMAGE]
# Files live in a Docker volume and belong to user 1000, as on a Linux host. Docker Desktop hides
# ownership problems on ordinary mounted folders.
set -eu
image="${1:-prahari-mask}"
volume=$(docker volume create)
host=$(mktemp -d)
trap 'docker volume rm "$volume" >/dev/null; rm -rf "$host"' EXIT

mask() { docker run --rm -i --network none -v "$volume:/data" "$@"; }
files() { mask --user 0 --entrypoint sh "$image" -c "$1"; }
check() {
  if [ "$2" = "$3" ]; then echo "ok   $1"; else
    printf 'FAIL %s\n  expected: %s\n  actual:   %s\n' "$1" "$2" "$3"
    exit 1
  fi
}

want='PAN [PAN_1], password is [SECRET_1] ₹'
files 'cat > /data/in.txt; chmod 600 /data/in.txt; chown -R 1000:1000 /data; chmod 700 /data' <<'EOF'
PAN ABCPE1234F, password is Rain@2020 ₹
EOF

check "standard input" "$want" "$(files 'cat /data/in.txt' | mask "$image")"
mask "$image" --input /data/in.txt --output /data/options.txt
check "--input and --output" "$want" "$(files 'cat /data/options.txt')"
mask "$image" /data/in.txt /data/plain.txt
check "two plain paths" "$want" "$(files 'cat /data/plain.txt')"
mask --user 1000:1000 --read-only --cpus 0.5 --memory 256m "$image" /data/in.txt /data/user.txt
check "ordinary user, read-only, half a CPU" "$want" "$(files 'cat /data/user.txt')"
check "the host user can read the result" "$want" "$(mask --user 1000:1000 --entrypoint cat "$image" /data/plain.txt)"
# Full host paths and no mount: the host shell opens the files, as benchmark/README.md shows.
files 'cat /data/in.txt' > "$host/input.txt"
sh -c 'docker run --rm -i --network none "$0" < "$1" > "$2"' "$image" "$host/input.txt" "$host/output.txt"
check "host paths without a mount" "$want" "$(cat "$host/output.txt")"
if mask "$image" /data/missing.txt /data/none.txt 2>/dev/null; then check "a missing input fails" failure success; fi
check "a missing input leaves no output" absent "$(files 'test -e /data/none.txt && echo present || echo absent')"
