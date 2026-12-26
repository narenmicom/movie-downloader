#!/usr/bin/env bash
# Run the Android SMB regression against an isolated, loopback-only Samba share.
set -euo pipefail
: "${FAMILY_DISPOSABLE_AVD:?Set FAMILY_DISPOSABLE_AVD to a disposable emulator serial}"
[[ "$FAMILY_DISPOSABLE_AVD" =~ ^emulator-[0-9]+$ ]]
device=(adb -s "$FAMILY_DISPOSABLE_AVD")
server=$(command -v samba-dot-org-smbd || command -v smbd)
stage=$(mktemp -d)
daemon=
cleanup() {
    "${device[@]}" reverse --remove tcp:1445 >/dev/null 2>&1 || true
    if [[ -n "$daemon" ]]; then
        kill "$daemon" 2>/dev/null || true
        wait "$daemon" 2>/dev/null || true
    fi
    rm -rf "$stage"
}
trap cleanup EXIT
umask 077
fixture="fixture-$(uuidgen | tr '[:upper:]' '[:lower:]')"
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
mkdir -p "$stage"/{state,private,cache,lock,pid,rpc} "$stage/files/$fixture/Kids"
echo first > "$stage/files/$fixture/Movie.mkv"
echo child > "$stage/files/$fixture/Kids/Movie.mkv"
echo hidden > "$stage/files/$fixture/note.txt"
echo "$(id -un) = movie-fixture" > "$stage/users"
cat > "$stage/smb.conf" <<CONF
[global]
 server role = standalone server
 netbios name = MOVIE-FIXTURE
 interfaces = 127.0.0.1
 bind interfaces only = yes
 smb ports = $port
 disable netbios = yes
 private dir = $stage/private
 state directory = $stage/state
 cache directory = $stage/cache
 lock directory = $stage/lock
 pid directory = $stage/pid
 ncalrpc dir = $stage/rpc
 passdb backend = tdbsam:$stage/private/passdb.tdb
 username map = $stage/users
 log file = $stage/samba.log
 load printers = no
 printing = bsd
 printcap name = /dev/null
[Movies]
 path = $stage/files
 read only = no
[ReadOnlyMovies]
 path = $stage/files
 read only = yes
CONF
printf '%s\n%s\n' "$fixture" "$fixture" | pdbedit -s "$stage/smb.conf" -a -t -u "$(id -un)" >/dev/null
"$server" -s "$stage/smb.conf" -F >"$stage/daemon.log" 2>&1 &
daemon=$!
for ((i=0; i<60; i++)); do
    if nc -z 127.0.0.1 "$port" 2>/dev/null; then break; fi
    if ! kill -0 "$daemon" 2>/dev/null; then cat "$stage/daemon.log" >&2; exit 1; fi
    sleep 1
done
"${device[@]}" reverse tcp:1445 "tcp:$port"
ANDROID_SERIAL="$FAMILY_DISPOSABLE_AVD" ./gradlew :androidApp:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=house.movies.library.SmbMoviesTest \
    "-Pandroid.testInstrumentationRunnerArguments.smbFixture=$fixture"
test -f "$stage/files/$fixture/Movie.mkv"
test ! -e "$stage/files/$fixture/Kids/Movie.mkv"
